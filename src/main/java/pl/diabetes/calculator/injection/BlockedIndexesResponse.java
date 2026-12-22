package pl.diabetes.calculator.injection;


import java.util.List;
import java.util.Map;

/** The site indexes {@code min..max} that exist and, per area, the sorted ones excluded from drawing. */
public record BlockedIndexesResponse(int min, int max, Map<Area, List<Integer>> blocked) {
}
