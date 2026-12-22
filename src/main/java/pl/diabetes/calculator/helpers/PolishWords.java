package pl.diabetes.calculator.helpers;

import morfologik.stemming.WordData;
import morfologik.stemming.polish.PolishStemmer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Polish words for the food search and the unit parser (docs §8.4): the base forms (lemmas) from the Morfologik
 * dictionary ("pierogów" → "pieróg", "szklankę" → "szklanka") and a lowercase form without Polish characters.
 */
public final class PolishWords {

    /** The stemmer keeps state between lookups, so one per thread. */
    private static final ThreadLocal<PolishStemmer> STEMMER = ThreadLocal.withInitial(PolishStemmer::new);

    private PolishWords() {
    }

    /** One reading of a word in the dictionary: its base form and its tag, e.g. "kompot", "subst:sg:gen:m3". */
    public record Analysis(String lemma, String tag) {
    }

    /** Every reading of a lowercase word; empty when the dictionary does not know it. */
    public static List<Analysis> analyses(String word) {
        List<Analysis> result = new ArrayList<>();
        for (WordData data : STEMMER.get()
                                    .lookup(word)) {
            // WordData is reused by the stemmer, so copy its values now
            CharSequence stem = data.getStem();
            CharSequence tag = data.getTag();
            if (stem != null && tag != null) {
                result.add(new Analysis(stem.toString(), tag.toString()));
            }
        }
        return result;
    }

    /** Lowercase, without Polish (and other) diacritics: "Łyżkę" → "lyzke". */
    public static String fold(String text) {
        String lower = text.toLowerCase(Locale.ROOT)
                           .replace('ł', 'l');
        return Normalizer.normalize(lower, Normalizer.Form.NFD)
                         .replaceAll("\\p{M}", "");
    }

    /** Whether the dictionary knows the word (in any form). */
    public static boolean isKnown(String word) {
        return !STEMMER.get()
                       .lookup(word.toLowerCase(Locale.ROOT))
                       .isEmpty();
    }

    /**
     * The folded base forms of a word, from the dictionary; the folded word itself when the dictionary does not know
     * it. Never empty.
     */
    public static Set<String> lemmas(String word) {
        Set<String> result = new LinkedHashSet<>();
        String lower = word.toLowerCase(Locale.ROOT);
        for (WordData data : STEMMER.get()
                                    .lookup(lower)) {
            CharSequence stem = data.getStem();
            if (stem != null && !stem.isEmpty()) {
                result.add(fold(stem.toString()));
            }
        }
        if (result.isEmpty()) {
            result.add(fold(lower));
        }
        return result;
    }
}
