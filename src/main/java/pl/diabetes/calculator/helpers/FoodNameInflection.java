package pl.diabetes.calculator.helpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The genitive of a food name for the rows of replies (docs §8.4): "2 kubki kompotu owocowego", "150 g jogurtu
 * naturalnego", "3 sztuki pierogów ruskich z kapustą". Only for display; Nightscout notes and the meal history keep
 * the name as it is in the food DB.
 * <p>
 * The name's head noun goes into the genitive in its own number, and the adjectives (and participles) agreeing with
 * it go with it. Inflection stops at the first preposition, conjunction, number or other word that does not agree
 * ("z kapustą" stays). Every form comes from the Morfologik dictionary: candidates are built from the word and its
 * base form with the Polish genitive endings, and a candidate is used only when the dictionary knows it as the
 * genitive of the same word. When a word before the head is unknown (brands: "Kinder Bueno") or the readings give
 * different results, the name stays unchanged.
 */
public final class FoodNameInflection {

    /** Words that end the inflected part of a name. */
    private static final Set<String> STOP_WORDS = Set.of("z", "ze", "w", "we", "na", "bez", "do", "po", "od", "dla",
                                                         "i", "oraz", "a", "o", "lub", "albo", "przy", "pod", "nad",
                                                         "u", "typu", "za", "ala", "à", "a'la");
    private static final Set<String> AGREEING = Set.of("adj", "ppas", "pact");
    private static final String[] ENDINGS = {"", "a", "u", "y", "i", "ii", "ji", "ów", "ow", "ej", "iej", "ego",
            "iego", "ich", "ych", "e", "ek", "ki", "ka"};
    private static final int MAX_CUT = 4;
    private static final List<String> GENDER_ORDER = List.of("m3", "f", "n2", "n1", "m2", "p3", "p2", "m1", "p1");
    /** "budyń" → "budyni-u", "łosoś" → "łososi-a". */
    private static final Map<Character, String> SOFT = Map.of('ń', "ni", 'ś', "si", 'ć', "ci", 'ź', "zi");
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> AGREEING_CACHE = new ConcurrentHashMap<>();

    private FoodNameInflection() {
    }

    /** The name with its head noun (and the adjectives agreeing with it) in the genitive; the name when unsure. */
    public static String genitive(String name) {
        if (name == null || name.isBlank()) {
            return name;
        }
        return CACHE.computeIfAbsent(name, FoodNameInflection::inflect);
    }

    /**
     * The adjective (base form) in the nominative agreeing with a noun as written: ("mały", "kromka") → "mała",
     * ("mały", "kromki") → "małe", ("duży", "plaster") → "duży". Null when the dictionary does not know the noun
     * ("g") or has no such form.
     */
    public static String agreeingAdjective(String adjective, String noun) {
        if (adjective == null || noun == null || noun.isBlank()) {
            return null;
        }
        return AGREEING_CACHE.computeIfAbsent(adjective + " " + noun, key -> {
            Word adjectiveWord = new Word(adjective);
            for (Agreement agreement : new Word(noun.trim()).nounAgreements()) {
                String form = adjectiveWord.nominativeAgreeingWith(agreement);
                if (form != null) {
                    return form;
                }
            }
            return "";
        }).transform(form -> form.isEmpty() ? null : form);
    }

    private static String inflect(String name) {
        String[] tokens = name.trim()
                              .split("\\s+");
        int span = inflectableSpan(tokens);
        if (span == 0) {
            return name;
        }
        List<Word> words = new ArrayList<>();
        for (int i = 0; i < span; i++) {
            words.add(new Word(tokens[i]));
        }
        Inflected best = null;
        boolean ambiguous = false;
        for (int head = 0; head < words.size(); head++) {
            // one result per head position: the noun's readings in gender order (m3 "batonu" before m2 "batona")
            Inflected atHead = null;
            for (Agreement agreement : words.get(head)
                                            .nounAgreements()) {
                Inflected result = inflectAround(words, head, agreement);
                if (result != null && (atHead == null || result.length > atHead.length)) {
                    atHead = result;
                }
            }
            if (atHead == null) {
                continue;
            }
            if (best == null || atHead.length > best.length) {
                best = atHead;
                ambiguous = false;
            } else if (atHead.length == best.length && !Arrays.equals(best.words, atHead.words)) {
                ambiguous = true;
            }
        }
        if (best == null || ambiguous) {
            return name;
        }
        String[] out = tokens.clone();
        System.arraycopy(best.words, 0, out, 0, best.words.length);
        return String.join(" ", out);
    }

    /** How many leading tokens may be inflected: up to the first stop word or token that is not a plain word. */
    private static int inflectableSpan(String[] tokens) {
        int span = 0;
        while (span < tokens.length && tokens[span].matches("\\p{L}+")
               && !STOP_WORDS.contains(tokens[span].toLowerCase(Locale.ROOT))) {
            span++;
        }
        return span;
    }

    /** The inflectable words with the inflected ones changed; {@code length}: how many from the start changed. */
    private record Inflected(String[] words, int length) {
    }

    /**
     * The words with the head at {@code head} in the genitive: every word before it must agree with it, the words
     * after it agree until the first that does not (from there they stay as written). Null when a form is missing.
     */
    private static Inflected inflectAround(List<Word> words, int head, Agreement agreement) {
        String[] result = new String[words.size()];
        for (int i = 0; i < words.size(); i++) {
            result[i] = words.get(i).written;
        }
        String headForm = words.get(head)
                               .genitive("subst", agreement);
        if (headForm == null) {
            return null;
        }
        result[head] = headForm;
        for (int i = 0; i < head; i++) {
            String form = words.get(i)
                               .agreeingGenitive(agreement);
            if (form == null) {
                return null;
            }
            result[i] = form;
        }
        int end = agreeing(words, head + 1, result, List.of(agreement));
        if (end < words.size() && Character.isLowerCase(words.get(end).written.charAt(0))) {
            // a noun in apposition ("bułka grahamka", "zupa krupnik"), then words agreeing with either noun
            for (Agreement second : words.get(end)
                                         .nounAgreements()) {
                if (!second.number()
                           .equals(agreement.number())) {
                    continue;
                }
                String form = words.get(end)
                                   .genitive("subst", second);
                if (form != null) {
                    result[end] = form;
                    end = agreeing(words, end + 1, result, List.of(second, agreement));
                    break;
                }
            }
        }
        return new Inflected(result, end);
    }

    /** Puts the words from {@code from} agreeing with one of the nouns into the genitive; the index after them. */
    private static int agreeing(List<Word> words, int from, String[] result, List<Agreement> nouns) {
        int end = from;
        while (end < words.size()) {
            String form = null;
            for (Agreement noun : nouns) {
                form = words.get(end)
                            .agreeingGenitive(noun);
                if (form != null) {
                    break;
                }
            }
            if (form == null) {
                break;
            }
            result[end++] = form;
        }
        return end;
    }

    /** The noun's number and gender that the other words of the name agree with. */
    record Agreement(String number, String gender) {
    }

    /** One tag of the dictionary split into its fields, each a set of alternatives ("m1.m2" → m1, m2). */
    record Tag(String pos, List<Set<String>> fields) {

        static List<Tag> parse(String tags) {
            List<Tag> result = new ArrayList<>();
            for (String tag : tags.split("\\+")) {
                String[] parts = tag.split(":");
                List<Set<String>> fields = new ArrayList<>();
                for (int i = 1; i < parts.length; i++) {
                    fields.add(new LinkedHashSet<>(Arrays.asList(parts[i].split("\\."))));
                }
                result.add(new Tag(parts[0], fields));
            }
            return result;
        }

        boolean has(int field, String value) {
            return fields.size() > field && fields.get(field)
                                                  .contains(value);
        }

        /** Number, case and gender as given, the other fields (degree, aspect, negation) sharing a value. */
        boolean matches(String pos, Agreement agreement, String grammaticalCase, Tag like) {
            if (!this.pos.equals(pos) || !has(0, agreement.number) || !has(1, grammaticalCase)
                || !has(2, agreement.gender)) {
                return false;
            }
            for (int i = 3; i < Math.min(fields.size(), like.fields.size()); i++) {
                if (fields.get(i)
                          .stream()
                          .noneMatch(like.fields.get(i)::contains)) {
                    return false;
                }
            }
            return true;
        }
    }

    /** A word of the name with its readings in the dictionary. */
    private static final class Word {

        private final String written;
        private final String lower;
        private final List<PolishWords.Analysis> analyses;

        Word(String written) {
            this.written = written;
            this.lower = written.toLowerCase(Locale.ROOT);
            this.analyses = PolishWords.analyses(lower);
        }

        /** The number and gender of every reading of the word as a noun in the nominative. */
        List<Agreement> nounAgreements() {
            Set<Agreement> result = new LinkedHashSet<>();
            for (PolishWords.Analysis analysis : analyses) {
                for (Tag tag : Tag.parse(analysis.tag())) {
                    if (tag.pos.equals("subst") && tag.has(1, "nom")) {
                        for (String number : tag.fields.get(0)) {
                            for (String gender : tag.fields.get(2)) {
                                result.add(new Agreement(number, gender));
                            }
                        }
                    }
                }
            }
            List<Agreement> ordered = new ArrayList<>(result);
            // singular first: "leczo" is the singular, not a plural with the genitive "lecz"
            ordered.sort(Comparator.comparing((Agreement agreement) -> !agreement.number()
                                                                                 .equals("sg"))
                                   .thenComparingInt(agreement -> genderRank(agreement.gender())));
            return ordered;
        }

        /** Inanimate first: food is rarely a person or an animal ("baton": "batonu" rather than "batona"). */
        private static int genderRank(String gender) {
            int rank = GENDER_ORDER.indexOf(gender);
            return rank < 0 ? GENDER_ORDER.size() : rank;
        }

        /** The genitive of this word as an adjective or participle agreeing in the nominative; null if it does not. */
        String agreeingGenitive(Agreement agreement) {
            for (String pos : AGREEING) {
                String form = genitive(pos, agreement);
                if (form != null) {
                    return form;
                }
            }
            return null;
        }

        /**
         * The genitive of this word as {@code pos} in the given number and gender, when the word is that in the
         * nominative; null otherwise or when no form is found (or the found forms differ).
         */
        String genitive(String pos, Agreement agreement) {
            Set<String> forms = new TreeSet<>(Comparator.comparingInt(String::length)
                                                        .thenComparing(Comparator.naturalOrder()));
            for (PolishWords.Analysis analysis : analyses) {
                for (Tag nominative : Tag.parse(analysis.tag())) {
                    if (nominative.matches(pos, agreement, "nom", nominative)) {
                        forms.addAll(forms(analysis.lemma(), pos, agreement, "gen", nominative));
                    }
                }
            }
            if (forms.isEmpty()) {
                return null;
            }
            if (forms.contains(lower)) {
                // indeclinable ("kakao", "awokado"): the rare declined forms of the dictionary sound wrong
                return written;
            }
            return withCaseOf(forms.iterator()
                                   .next());
        }

        /**
         * This word (an adjective) in the nominative agreeing with a noun: "mały" for (pl, f) → "małe"; null when the
         * dictionary has no such form.
         */
        String nominativeAgreeingWith(Agreement agreement) {
            for (PolishWords.Analysis analysis : analyses) {
                for (Tag like : Tag.parse(analysis.tag())) {
                    if (!AGREEING.contains(like.pos)) {
                        continue;
                    }
                    Set<String> found = new TreeSet<>(Comparator.comparingInt(String::length)
                                                                .thenComparing(Comparator.naturalOrder()));
                    found.addAll(forms(analysis.lemma(), like.pos, agreement, "nom", like));
                    if (!found.isEmpty()) {
                        return found.iterator()
                                    .next();
                    }
                }
            }
            return null;
        }

        /** The forms of the word {@code lemma} as {@code pos} in the case, number and gender, like {@code like}. */
        private Set<String> forms(String lemma, String pos, Agreement agreement, String grammaticalCase, Tag like) {
            Set<String> result = new LinkedHashSet<>();
            for (String candidate : candidates(lemma)) {
                for (PolishWords.Analysis analysis : PolishWords.analyses(candidate)) {
                    if (!analysis.lemma()
                                 .equals(lemma)) {
                        continue;
                    }
                    for (Tag tag : Tag.parse(analysis.tag())) {
                        if (tag.matches(pos, agreement, grammaticalCase, like)) {
                            result.add(candidate);
                        }
                    }
                }
            }
            return result;
        }

        /** Possible genitives: the word and its base form cut by up to 4 letters, a vowel changed, plus an ending. */
        private Set<String> candidates(String lemma) {
            Set<String> stems = new LinkedHashSet<>();
            for (String base : List.of(lower, lemma.toLowerCase(Locale.ROOT))) {
                for (int cut = 0; cut <= MAX_CUT && cut < base.length(); cut++) {
                    String stem = base.substring(0, base.length() - cut);
                    stems.add(stem);
                    stems.addAll(alternations(stem));
                }
            }
            Set<String> result = new LinkedHashSet<>();
            for (String stem : stems) {
                for (String ending : ENDINGS) {
                    result.add(stem + ending);
                }
            }
            return result;
        }

        /** "pieróg" → "pierog", "płatek" → "płatk", "kromk" → "kromek", "jabłk" → "jabłek". */
        private static List<String> alternations(String stem) {
            List<String> result = new ArrayList<>();
            int lastO = stem.lastIndexOf('ó');
            if (lastO >= 0) {
                result.add(stem.substring(0, lastO) + 'o' + stem.substring(lastO + 1));
            }
            int lastPlainO = stem.lastIndexOf('o');
            if (lastPlainO >= 0) {
                result.add(stem.substring(0, lastPlainO) + 'ó' + stem.substring(lastPlainO + 1));
            }
            if (stem.length() >= 4 && stem.startsWith("ie", stem.length() - 3)) {
                result.add(stem.substring(0, stem.length() - 3) + stem.charAt(stem.length() - 1));
            }
            String soft = SOFT.get(stem.charAt(stem.length() - 1));
            if (soft != null) {
                result.add(stem.substring(0, stem.length() - 1) + soft);
            }
            if (stem.length() >= 3 && stem.charAt(stem.length() - 2) == 'e') {
                result.add(stem.substring(0, stem.length() - 2) + stem.charAt(stem.length() - 1));
            }
            if (stem.length() >= 2) {
                String start = stem.substring(0, stem.length() - 1);
                char last = stem.charAt(stem.length() - 1);
                result.add(start + 'e' + last);
                result.add(start + "ie" + last);
            }
            return result;
        }

        /** The form with the written word's capitals: "Kompot" → "Kompotu". */
        private String withCaseOf(String form) {
            if (written.equals(written.toUpperCase(Locale.ROOT)) && written.length() > 1) {
                return form.toUpperCase(Locale.ROOT);
            }
            if (Character.isUpperCase(written.charAt(0))) {
                return Character.toUpperCase(form.charAt(0)) + form.substring(1);
            }
            return form;
        }
    }
}
