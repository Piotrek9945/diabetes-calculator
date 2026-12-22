package pl.diabetes.calculator.helpers;

import lombok.extern.slf4j.Slf4j;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.FuzzyQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * The food search of "Dodaj posiłek" (docs §8.4, AD-25): finds the one food of the food DB closest to the food name of
 * a query. Replaced the chain of name matchers on 21.12.2026.
 * <p>
 * Every name of every food is a document of an in-memory Lucene index, with the base forms of its words (Polish
 * Morfologik dictionary, "pierogów ruskich" → "pieróg ruski") and the words themselves, folded (lowercase, no Polish
 * characters). The index gives the candidates (same base form, a typo away, same beginning); they are then ranked:
 * <ol>
 *     <li>every word of the query must match a word of the name (else it is not a candidate);</li>
 *     <li>score: 0.6 × the share of the name's words the query matched (fewer extra words = closer) + 0.4 × how
 *     well the query's words matched (same word 1, same base form 0.95, same beginning 0.85, typo 0.75);</li>
 *     <li>ties: without a unit in the query a food counted in pieces or portions before the others, grams last;
 *     then the food eaten more often (meal history); then the shorter name; then the older food.</li>
 * </ol>
 * Text in round brackets is not part of a name, and short words like "z", "w", "na" are left out.
 */
@Component
@Slf4j
public class FoodSearchService {

    static final double EXACT = 1.0;
    static final double SAME_BASE_FORM = 0.95;
    static final double SAME_BEGINNING = 0.85;
    static final double TYPO = 0.75;
    private static final Set<String> STOP_WORDS = Set.of("z", "ze", "w", "we", "na", "do", "i", "oraz", "a", "o",
                                                         "od", "po", "dla");
    private static final List<String> PREFERRED_UNITS = List.of("sztuka", "porcja");
    private static final int CANDIDATES = 200;
    private static final Duration USAGE_TTL = Duration.ofMinutes(10);
    private static final String FIELD_FORMS = "forms";
    private static final String FIELD_WORDS = "words";
    private static final String FIELD_NAME = "name";

    private final FoodCache foodCache;
    private final MealHistoryRepository mealHistoryRepository;

    private volatile Index index;
    private volatile Map<String, Long> usage;
    private volatile Instant usageLoadedAt = Instant.EPOCH;

    public FoodSearchService(FoodCache foodCache, MealHistoryRepository mealHistoryRepository) {
        this.foodCache = foodCache;
        this.mealHistoryRepository = mealHistoryRepository;
    }

    /** A word of a name or query: folded as written, its folded base forms, and whether the dictionary knows it. */
    record Word(String folded, Set<String> baseForms, boolean known) {
    }

    /** A ranked food: its best name's score; {@code mainName} when that name is the food's first one. */
    public record Match(FoodItem food, String matchedName, double score, boolean mainName) {
    }

    /** The closest food with this unit (a query with a count). */
    public Optional<FoodItem> best(String name, String unit) {
        return ranked(name, unit).stream()
                                 .findFirst()
                                 .map(match -> match.food()
                                                    .copy());
    }

    /** The closest food in any unit (a query without a count). */
    public Optional<FoodItem> best(String name) {
        return best(name, null);
    }

    /**
     * The closest food counted in a unit other than grams (a query with a count but no unit: "dwa kiwi", "jedna
     * chleba" of a food counted in slices).
     */
    public Optional<FoodItem> bestCounted(String name) {
        return ranked(name, null).stream()
                                 .filter(match -> !"g".equals(match.food()
                                                                   .getUnit()))
                                 .findFirst()
                                 .map(match -> match.food()
                                                    .copy());
    }

    /**
     * @param unit only foods with this unit; null for any unit (then pieces and portions first, grams last)
     * @return all matching foods, best first (the cached objects: copy before changing)
     */
    public List<Match> ranked(String name, String unit) {
        List<Word> query = words(name);
        if (query.isEmpty()) {
            return List.of();
        }
        Index current = index();
        Map<Integer, Match> bestByFood = new HashMap<>();
        for (int doc : current.candidates(query)) {
            IndexedName indexed = current.names.get(doc);
            FoodItem food = current.foods.get(indexed.food);
            if (unit != null && !unit.equals(food.getUnit())) {
                continue;
            }
            double score = score(query, indexed.words);
            if (score <= 0) {
                continue;
            }
            Match match = new Match(food, indexed.text, score, indexed.position == 0);
            bestByFood.merge(indexed.food, match, FoodSearchService::better);
        }
        if (bestByFood.isEmpty()) {
            return List.of();
        }
        Map<String, Long> counts = bestByFood.size() > 1 ? usage() : Map.of();
        Comparator<Map.Entry<Integer, Match>> order = Comparator.comparingDouble(
                (Map.Entry<Integer, Match> e) -> -round(e.getValue()
                                                         .score()));
        if (unit == null) {
            order = order.thenComparingInt(e -> unitRank(e.getValue()
                                                          .food()
                                                          .getUnit()));
        }
        order = order.thenComparing(e -> !e.getValue()
                                           .mainName())
                     .thenComparingLong(e -> -counts.getOrDefault(e.getValue()
                                                                   .food()
                                                                   .get_id(), 0L))
                     .thenComparingInt(e -> e.getValue()
                                             .matchedName()
                                             .length())
                     .thenComparingInt(Map.Entry::getKey);
        return bestByFood.entrySet()
                         .stream()
                         .sorted(order)
                         .map(Map.Entry::getValue)
                         .toList();
    }

    /** Whether a query for {@code query} would find a food with these names (in any unit). */
    public static boolean matches(List<String> names, String query) {
        List<Word> queryWords = words(query);
        if (queryWords.isEmpty()) {
            return false;
        }
        return names.stream()
                    .anyMatch(name -> score(queryWords, words(cutBrackets(name))) > 0);
    }

    private static Match better(Match a, Match b) {
        if (round(a.score()) != round(b.score())) {
            return a.score() > b.score() ? a : b;
        }
        return a.mainName() || !b.mainName() ? a : b;
    }

    /**
     * 0 when a query word matches no word of the name, or the name has "bez X" and the query has X without "bez"
     * ("piernik z lukrem" is not "piernik bez lukru"; "piernik" still finds it); else 0.6 × share of the name's words matched + 0.4 × the mean
     * quality of the query words' matches.
     */
    static double score(List<Word> query, List<Word> name) {
        if (name.isEmpty() || contradictsWithout(query, name)) {
            return 0;
        }
        boolean[] nameMatched = new boolean[name.size()];
        double quality = 0;
        for (Word q : query) {
            double best = 0;
            for (int i = 0; i < name.size(); i++) {
                double m = match(q, name.get(i));
                if (m > 0) {
                    nameMatched[i] = true;
                }
                best = Math.max(best, m);
            }
            if (best == 0) {
                return 0;
            }
            quality += best;
        }
        int matched = 0;
        for (boolean b : nameMatched) {
            if (b) {
                matched++;
            }
        }
        return 0.6 * matched / name.size() + 0.4 * quality / query.size();
    }

    private static boolean contradictsWithout(List<Word> query, List<Word> name) {
        if (query.stream()
                 .anyMatch(word -> "bez".equals(word.folded()))) {
            return false;
        }
        for (int i = 0; i + 1 < name.size(); i++) {
            if ("bez".equals(name.get(i)
                                 .folded())) {
                Word without = name.get(i + 1);
                if (query.stream()
                         .anyMatch(word -> match(word, without) > 0)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * How well a query word matches a word of a name: 1 the same word, 0.95 the same base form, 0.85 the same
     * beginning ("jogurt" - "jogurtowy"), 0.75 a typo apart (only for a query word the dictionary does not know, so
     * "pieluszek" is not "paluszek"), else 0. Base forms count only when equal: "pieczony" has the base form "piec".
     */
    static double match(Word query, Word name) {
        String q = query.folded();
        String n = name.folded();
        if (q.equals(n)) {
            return EXACT;
        }
        if (!Collections.disjoint(query.baseForms(), name.baseForms())) {
            return SAME_BASE_FORM;
        }
        if (sameBeginning(q, n)) {
            return SAME_BEGINNING;
        }
        if (!query.known()) {
            int allowed = allowedEdits(Math.min(q.length(), n.length()));
            if (allowed > 0 && Math.abs(q.length() - n.length()) <= 1 && distance(q, n) <= allowed) {
                return TYPO;
            }
        }
        return 0;
    }

    /** One word starts with the other, at least 4 letters long, and is at most 3 letters longer ("jogurt" - "jogurtowy"). */
    private static boolean sameBeginning(String x, String y) {
        String shorter = x.length() <= y.length() ? x : y;
        String longer = shorter == x ? y : x;
        return shorter.length() >= 4 && longer.length() - shorter.length() <= 3 && longer.startsWith(shorter);
    }

    static int allowedEdits(int length) {
        if (length >= 8) {
            return 2;
        }
        return length >= 4 ? 1 : 0;
    }

    private static Set<String> forms(Word word) {
        Set<String> forms = new LinkedHashSet<>(word.baseForms());
        forms.add(word.folded());
        return forms;
    }

    /** The words of a text without the short linking ones ("z", "na", ...). */
    static List<Word> words(String text) {
        if (text == null) {
            return List.of();
        }
        List<Word> words = new ArrayList<>();
        for (String raw : text.split("[^\\p{L}\\p{N}]+")) {
            if (raw.isEmpty()) {
                continue;
            }
            String folded = PolishWords.fold(raw);
            if (STOP_WORDS.contains(folded)) {
                continue;
            }
            words.add(new Word(folded, PolishWords.lemmas(raw), PolishWords.isKnown(raw)));
        }
        return words;
    }

    /** "chleb (razowy)" → "chleb ". */
    static String cutBrackets(String name) {
        return name.replaceAll("\\([^)]*\\)", " ");
    }

    private static int unitRank(String unit) {
        int preferred = PREFERRED_UNITS.indexOf(unit);
        if (preferred >= 0) {
            return preferred;
        }
        return "g".equals(unit) ? PREFERRED_UNITS.size() + 1 : PREFERRED_UNITS.size();
    }

    private static double round(double score) {
        return Math.round(score * 1000) / 1000.0;
    }

    static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    private Map<String, Long> usage() {
        Map<String, Long> current = usage;
        if (current != null && Instant.now()
                                       .isBefore(usageLoadedAt.plus(USAGE_TTL))) {
            return current;
        }
        Map<String, Long> loaded = new HashMap<>();
        try {
            List<Object[]> rows = mealHistoryRepository.countMealsByFood();
            if (rows != null) {
                for (Object[] row : rows) {
                    loaded.put((String) row[0], ((Number) row[1]).longValue());
                }
            }
        } catch (RuntimeException e) {
            log.warn("Meal counts for the food search not loaded: {}", e.getMessage());
            return current == null ? Map.of() : current;
        }
        usage = loaded;
        usageLoadedAt = Instant.now();
        return loaded;
    }

    private Index index() {
        long version = foodCache.getVersion();
        Index current = index;
        if (current != null && current.version == version) {
            return current;
        }
        synchronized (this) {
            if (index == null || index.version != version) {
                index = new Index(version, foodCache.getFoodItems());
            }
            return index;
        }
    }

    /** {@code position}: index of the name among the food's names (0 = main name). */
    private record IndexedName(int food, int position, String text, List<Word> words) {
    }

    /** The Lucene index of one version of the food list: one document per name. */
    private static final class Index {
        final long version;
        final List<FoodItem> foods;
        final List<IndexedName> names = new ArrayList<>();
        final IndexSearcher searcher;

        Index(long version, List<FoodItem> foods) {
            this.version = version;
            this.foods = List.copyOf(foods);
            ByteBuffersDirectory directory = new ByteBuffersDirectory();
            try (IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig(new WhitespaceAnalyzer()))) {
                for (int f = 0; f < this.foods.size(); f++) {
                    List<String> foodNames = this.foods.get(f)
                                                       .nameList();
                    for (int position = 0; position < foodNames.size(); position++) {
                        String name = foodNames.get(position);
                        List<Word> words = words(cutBrackets(name));
                        if (words.isEmpty()) {
                            continue;
                        }
                        Document doc = new Document();
                        doc.add(new StoredField(FIELD_NAME, names.size()));
                        doc.add(new TextField(FIELD_FORMS, String.join(" ", words.stream()
                                                                                 .flatMap(w -> forms(w).stream())
                                                                                 .toList()), Field.Store.NO));
                        doc.add(new TextField(FIELD_WORDS, String.join(" ", words.stream()
                                                                                 .map(Word::folded)
                                                                                 .toList()), Field.Store.NO));
                        writer.addDocument(doc);
                        names.add(new IndexedName(f, position, name, words));
                    }
                }
                writer.commit();
                this.searcher = new IndexSearcher(DirectoryReader.open(directory));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            log.info("Food search index built: {} foods, {} names", this.foods.size(), names.size());
        }

        /** Documents with at least one word like a query word; ranked afterwards in Java. */
        List<Integer> candidates(List<Word> query) {
            BooleanQuery.Builder builder = new BooleanQuery.Builder();
            for (Word word : query) {
                for (String form : forms(word)) {
                    builder.add(new TermQuery(new Term(FIELD_FORMS, form)), BooleanClause.Occur.SHOULD);
                }
                String folded = word.folded();
                int edits = allowedEdits(folded.length());
                if (edits > 0) {
                    builder.add(new FuzzyQuery(new Term(FIELD_WORDS, folded), edits, 1), BooleanClause.Occur.SHOULD);
                }
                if (folded.length() >= 4) {
                    builder.add(new PrefixQuery(new Term(FIELD_WORDS, folded.substring(0, Math.max(4,
                                                                                                    folded.length() - 3)))),
                                BooleanClause.Occur.SHOULD);
                }
            }
            try {
                List<Integer> result = new ArrayList<>();
                for (ScoreDoc hit : searcher.search(builder.build(), CANDIDATES).scoreDocs) {
                    result.add(searcher.storedFields()
                                       .document(hit.doc)
                                       .getField(FIELD_NAME)
                                       .numericValue()
                                       .intValue());
                }
                return result;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
