package pl.diabetes.calculator.injection;



import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class InjectionSelector {

    private static final Integer ROW_NUMBER = 5;
    private static final Integer END_INDEX = 32;
    private static final Integer COL_NUMBER = END_INDEX / ROW_NUMBER;
    private static final Integer START_INDEX = 1;
    public static final int MIN_INDEX = START_INDEX;
    public static final int MAX_INDEX = END_INDEX;

    /** True when the site of this insertion can be used again. */
    public static boolean isTooOld(Injection injection) {
        return !blockedUntil(injection).isAfter(LocalDateTime.now());
    }

    /**
     * Until when the site of this insertion stays blocked: a sensor 90 days, an infusion set 30 days; a problem may
     * block it longer ({@link InfusionSetProblem#getBlockDays()}: big pain 180 days, a vein 360 days).
     */
    public static LocalDateTime blockedUntil(Injection injection) {
        return injection.getDate()
                        .plusDays(blockDays(injection));
    }

    /** The normal block of an insertion without a problem: a sensor 90 days, an infusion set 30. */
    public static int normalBlockDays(InjectionType type) {
        return type == InjectionType.SENSOR ? 90 : 30;
    }

    private static int blockDays(Injection injection) {
        int normal = normalBlockDays(injection.getInjectionType());
        InfusionSetProblem problem = injection.getProblem();
        if (problem == null) {
            return normal;
        }
        int problemDays = problem == InfusionSetProblem.CUSTOM
                ? Math.max(0, injection.getProblemBlockDays() == null ? 0 : injection.getProblemBlockDays())
                : problem.getBlockDays();
        return Math.max(normal, problemDays);
    }

    /** The problem as text (a template's label or the typed text); null when the insertion has no problem. */
    public static String problemDescription(Injection injection) {
        InfusionSetProblem problem = injection.getProblem();
        if (problem == null || problem == InfusionSetProblem.NORMALLY_USED) {
            return null;
        }
        if (problem == InfusionSetProblem.CUSTOM) {
            String text = injection.getProblemText();
            return text == null || text.isBlank() ? problem.getLabel() : text.trim();
        }
        return problem.getLabel();
    }

    /** Days the insertion blocks its site: the normal period or longer because of its problem. */
    public static int blockDaysOf(Injection injection) {
        return blockDays(injection);
    }

    /**
     * Why this insertion blocks its site, in Polish: "sensor (90 dni)", "zestaw infuzyjny (30 dni)",
     * "Zakładając wkłucie trafiłem w żyłę (360 dni)".
     */
    public static String blockReason(Injection injection) {
        InfusionSetProblem problem = injection.getProblem();
        String described = problemDescription(injection);
        String what = described != null ? described
                : injection.getInjectionType() == InjectionType.SENSOR ? "sensor" : "zestaw infuzyjny";
        return "%s (%d dni)".formatted(what, blockDays(injection));
    }

    public static Set<Integer> getNeighbours(Integer elementIndex) {
        return getNeighboursInTwoDimensionalMatrix(ROW_NUMBER, COL_NUMBER, elementIndex).stream()
                                                                                        .filter(index -> getAvailableIndexes().contains(
                                                                                                index))
                                                                                        .collect(Collectors.toSet());
    }

    static Set<Integer> getNeighboursInTwoDimensionalMatrix(Integer rowNumber, Integer colNumber, Integer elementIndex) {
        Set<Integer> neighbors = new HashSet<>();

        if (elementIndex < 1 || elementIndex > rowNumber * colNumber) {
            return neighbors; // Return empty set if index is out of bounds.
        }

        // Convert linear index to corresponding row and column in the two-dimensional array.
        int targetRowIndex = (elementIndex - 1) / colNumber;
        int targetColIndex = (elementIndex - 1) % colNumber;

        /* Define relative positions for neighboring cells */
        int[] dRow = {-2, -1, 0, 0, +1, +2};
        int[] dCol = {0, 0, -1, +1, 0, 0};

        /* Loop through each direction to find valid neighbor positions */
        for (int i = 0; i < dRow.length; i++) {
            int newRow = targetRowIndex + dRow[i];
            int newCol = targetColIndex + dCol[i];

            /* Check if the new position is within bounds */
            if (newRow >= 0 && newRow < rowNumber && newCol >= 0 && newCol < colNumber) {
                /* Calculate neighbor's value based on its position */
                Integer neighborValue = newRow * colNumber + newCol + 1;
                neighbors.add(neighborValue);
            }
        }

        return neighbors;
    }

    /** Every site index that exists, blocked ones included. */
    public static Set<Integer> getAvailableIndexes() {
        return IntStream.rangeClosed(START_INDEX, END_INDEX)
                        .boxed()
                        .collect(Collectors.toSet());
    }

    /** The site indexes that can be drawn: all of them without the ones the owner blocked. */
    public static Set<Integer> getAvailableIndexes(Set<Integer> blocked) {
        Set<Integer> indexes = getAvailableIndexes();
        indexes.removeAll(blocked);
        return indexes;
    }
}
