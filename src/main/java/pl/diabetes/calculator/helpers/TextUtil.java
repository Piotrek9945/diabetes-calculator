package pl.diabetes.calculator.helpers;

import pl.diabetes.calculator.model.PreparedText;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TextUtil {

    public static boolean isTextContainEveryWord(PreparedText itemText, PreparedText searchText) {
        List<String> searchTextWords = new ArrayList<>(Arrays.stream(searchText.get()
                                                                               .split(MessageResponseUtil.SPACE))
                                                             .toList());

        for (String searchTextWord : searchTextWords) {
            if (!itemText.get()
                         .toLowerCase()
                         .contains(searchTextWord.toLowerCase())) {
                return false;
            }
        }

        return true;
    }

    public static boolean isEachTextWordContainsCorrespondingWord(PreparedText itemText, PreparedText searchText) {
        List<String> itemTextWords = new ArrayList<>(Arrays.stream(itemText.get()
                                                                           .split(MessageResponseUtil.SPACE))
                                                           .toList());
        List<String> searchTextWords = new ArrayList<>(Arrays.stream(searchText.get()
                                                                               .split(MessageResponseUtil.SPACE))
                                                             .toList());
        if (itemTextWords.size() != searchTextWords.size()) {
            return false;
        }
        for (int i = 0; i < itemTextWords.size(); i++) {
            if (!itemTextWords.get(i)
                              .toLowerCase()
                              .contains(searchTextWords.get(i)
                                                       .toLowerCase())) {
                return false;

            }
        }
        return true;
    }

    public static String cutEachWordEndLetter(PreparedText text, int letterCount) {
        List<String> words = new ArrayList<>(Arrays.stream(text.get()
                                                               .split(MessageResponseUtil.SPACE))
                                                   .filter(s -> s.length() > letterCount)
                                                   .toList());
        List<String> newWords = new ArrayList<>();
        words.forEach(el -> newWords.add(el.substring(0, el.length() - letterCount)));
        return String.join(MessageResponseUtil.SPACE, newWords);
    }

    public static String getWord(PreparedText text, int wordIndex) {
        List<String> words = new ArrayList<>(Arrays.stream(text.get()
                                                               .split(MessageResponseUtil.SPACE))
                                                   .toList());
        try {
            return words.get(wordIndex);
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    public static String getFirstWord(PreparedText text) {
        return getWord(text, 0);
    }

    public static String getLastWord(PreparedText text) {
        int lastSpaceIndex = text.get()
                                 .lastIndexOf(" ");
        if (lastSpaceIndex == -1) {
            return text.get();
        }
        return text.get()
                   .substring(lastSpaceIndex + 1);
    }

    public static String cutLastWord(String text) {
        return text.replace(" " + getLastWord(new PreparedText(text)), "");
    }

    public static String replaceFirstWord(PreparedText text, String replacement) {
        List<String> words = new ArrayList<>(Arrays.stream(text.get()
                                                               .split(MessageResponseUtil.SPACE))
                                                   .toList());
        List<String> resultWords = new ArrayList<>();
        resultWords.add(replacement);
        resultWords.addAll(words.subList(1, words.size()));
        return String.join(MessageResponseUtil.SPACE, resultWords);
    }

    public static String getStringStartingFromWordWithIndex(PreparedText text, int index) {
        List<String> words = new ArrayList<>(Arrays.stream(text.get()
                                                               .split(MessageResponseUtil.SPACE))
                                                   .toList());
        for (int i = 0; i < index; i++) {
            words.remove(0);
        }

        return String.join(MessageResponseUtil.SPACE, words);
    }
}
