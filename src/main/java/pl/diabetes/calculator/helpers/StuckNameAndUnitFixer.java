package pl.diabetes.calculator.helpers;

import pl.diabetes.calculator.model.PreparedText;

public class StuckNameAndUnitFixer {
    public static PreparedText applyIfNeeded(PreparedText preparedText) {
        String firstWordInQuery = TextUtil.getFirstWord(preparedText);
        if (isAllLetters(firstWordInQuery) || isAllDigits(firstWordInQuery) || firstWordInQuery.endsWith("%")) {
            return preparedText;
        }

        int firstLetterIndex = getFirstLetterIndex(firstWordInQuery);
        if (firstLetterIndex < 0) { // no letter, e.g. a decimal count "1.7"
            return preparedText;
        }
        String firstPart = firstWordInQuery.substring(0, firstLetterIndex);
        String secondPart = firstWordInQuery.substring(firstLetterIndex);

        boolean canBeFixed = isAllDigits(firstPart) && isAllLetters(secondPart);
        if (canBeFixed) {
            return new PreparedText(TextUtil.replaceFirstWord(preparedText, firstPart + " " + secondPart));
        }
        return preparedText;
    }

    private static int getFirstLetterIndex(String input) {
        int firstLetterIndex = -1;
        for (int i = 0; i < input.length(); i++) {
            if (Character.isLetter(input.charAt(i))) {
                firstLetterIndex = i;
                break;
            }
        }
        return firstLetterIndex;
    }

    private static boolean isAllDigits(String str) {
        for (char c : str.toCharArray()) {
            if (!Character.isDigit(c)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAllLetters(String str) {
        for (char c : str.toCharArray()) {
            if (!Character.isLetter(c)) {
                return false;
            }
        }
        return true;
    }
}
