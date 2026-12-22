package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.report.data.FoodPortion;
import pl.diabetes.calculator.report.data.MealEpisode;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How often food groups are eaten ({@link FoodGroup}), from the logged meals. The food DB has no micronutrients, so
 * this is the base for possible diet gaps; coverage and confidence say how far the logs can be trusted.
 */
public final class FoodPatternAnalyzer {

    /** Most frequent unclassified names passed to the agent (and useful to extend the keywords). */
    static final int UNCLASSIFIED_LIMIT = 30;
    static final int EXAMPLES = 4;

    private FoodPatternAnalyzer() {
    }

    /**
     * @param coveragePct   meals with at least one food name, of all meals
     * @param classifiedPct food portions put into a group, of all portions
     * @param confidence    "wysoka", "średnia" or "niska": how far a missing group means a missing food
     * @param absentGroups  groups never seen in the logs: the main signal for gaps
     */
    public record FoodPatterns(String from, String to, int days, int daysWithMeals, int meals, int mealsWithFoodNames,
                               int portions, int classifiedPortions, Integer coveragePct, Integer classifiedPct,
                               String confidence, List<GroupStat> groups, List<String> absentGroups,
                               List<NameCount> unclassified, List<String> notes) {
    }

    /**
     * @param daysPerWeek    days with the group per 7 days with logged meals
     * @param kcalSharePct   share of the logged kcal (portions with nutrients only); groups overlap, so shares can
     *                       add up to more than 100
     */
    public record GroupStat(String code, String label, String supplies, int portions, int days, double daysPerWeek,
                            Integer kcalSharePct, Integer proteinSharePct, List<String> examples) {
    }

    public record NameCount(String name, int count) {
    }

    public static FoodPatterns analyze(List<MealEpisode> meals, ZoneId zone, LocalDate from, LocalDate to) {
        int days = (int) ChronoUnit.DAYS.between(from, to) + 1;
        Set<LocalDate> mealDays = new HashSet<>();
        int mealCount = 0;
        int withNames = 0;
        int portions = 0;
        int classified = 0;
        double kcal = 0;
        double protein = 0;
        Map<FoodGroup, Set<LocalDate>> groupDays = new EnumMap<>(FoodGroup.class);
        Map<FoodGroup, Integer> groupPortions = new EnumMap<>(FoodGroup.class);
        Map<FoodGroup, Double> groupKcal = new EnumMap<>(FoodGroup.class);
        Map<FoodGroup, Double> groupProtein = new EnumMap<>(FoodGroup.class);
        Map<FoodGroup, Map<String, Integer>> groupNames = new EnumMap<>(FoodGroup.class);
        Map<String, Integer> unclassified = new LinkedHashMap<>();

        for (MealEpisode m : meals) {
            LocalDate day = java.time.Instant.ofEpochMilli(m.start())
                                             .atZone(zone)
                                             .toLocalDate();
            if (day.isBefore(from) || day.isAfter(to)) {
                continue;
            }
            mealCount++;
            mealDays.add(day);
            if (!m.foods()
                  .isEmpty()) {
                withNames++;
            }
            for (FoodPortion f : m.foods()) {
                portions++;
                if (f.energy() != null) {
                    kcal += f.energy();
                }
                if (f.protein() != null) {
                    protein += f.protein();
                }
                Set<FoodGroup> groups = FoodGroupClassifier.classify(f);
                if (groups.isEmpty()) {
                    unclassified.merge(f.name(), 1, Integer::sum);
                    continue;
                }
                classified++;
                for (FoodGroup g : groups) {
                    groupDays.computeIfAbsent(g, k -> new HashSet<>())
                             .add(day);
                    groupPortions.merge(g, 1, Integer::sum);
                    if (f.energy() != null) {
                        groupKcal.merge(g, f.energy(), Double::sum);
                    }
                    if (f.protein() != null) {
                        groupProtein.merge(g, f.protein(), Double::sum);
                    }
                    groupNames.computeIfAbsent(g, k -> new LinkedHashMap<>())
                              .merge(f.name(), 1, Integer::sum);
                }
            }
        }

        int daysWithMeals = mealDays.size();
        List<GroupStat> stats = new ArrayList<>();
        List<String> absent = new ArrayList<>();
        for (FoodGroup g : FoodGroup.values()) {
            Integer n = groupPortions.get(g);
            if (n == null) {
                absent.add(g.label());
                continue;
            }
            int d = groupDays.get(g)
                             .size();
            stats.add(new GroupStat(g.name(), g.label(), g.supplies(), n, d,
                                    daysWithMeals == 0 ? 0 : round1(d * 7.0 / daysWithMeals),
                                    share(groupKcal.get(g), kcal), share(groupProtein.get(g), protein),
                                    top(groupNames.get(g), EXAMPLES).stream()
                                                                    .map(NameCount::name)
                                                                    .toList()));
        }
        stats.sort(Comparator.comparingDouble(GroupStat::daysPerWeek)
                             .reversed());

        Integer coverage = mealCount == 0 ? null : (int) Math.round(100.0 * withNames / mealCount);
        Integer classifiedPct = portions == 0 ? null : (int) Math.round(100.0 * classified / portions);
        String confidence = confidence(coverage, daysWithMeals);
        List<String> notes = new ArrayList<>();
        notes.add("Brak grupy w logach nie znaczy, że jej nie ma w diecie: przekąski i posiłki bez bolusa lub bez "
                          + "kalkulatora nie są zapisywane.");
        notes.add("dni/tydzień liczone na dni z zapisanymi posiłkami; grupy się nakładają (np. kanapka z szynką i "
                          + "serem), więc udziały kcal mogą dać razem ponad 100%.");
        if (coverage != null && coverage < 70) {
            notes.add("Tylko %d%% posiłków ma nazwy produktów; reszta to same węglowodany (AAPS, dodane ręcznie)."
                              .formatted(coverage));
        }
        if (classifiedPct != null && classifiedPct < 70) {
            notes.add("Tylko %d%% produktów przypisano do grup; nieprzypisane są w 'unclassified'."
                              .formatted(classifiedPct));
        }
        return new FoodPatterns(from.toString(), to.toString(), days, daysWithMeals, mealCount, withNames, portions,
                                classified, coverage, classifiedPct, confidence, stats, absent,
                                top(unclassified, UNCLASSIFIED_LIMIT), notes);
    }

    /** "wysoka" with ≥70% named meals on ≥45 days, "średnia" with ≥40% on ≥20 days, else "niska". */
    static String confidence(Integer coverage, int daysWithMeals) {
        if (coverage == null) {
            return "niska";
        }
        if (coverage >= 70 && daysWithMeals >= 45) {
            return "wysoka";
        }
        if (coverage >= 40 && daysWithMeals >= 20) {
            return "średnia";
        }
        return "niska";
    }

    private static Integer share(Double part, double total) {
        return part == null || total <= 0 ? null : (int) Math.round(100.0 * part / total);
    }

    private static List<NameCount> top(Map<String, Integer> counts, int limit) {
        if (counts == null) {
            return List.of();
        }
        return counts.entrySet()
                     .stream()
                     .sorted(Map.Entry.<String, Integer>comparingByValue()
                                      .reversed())
                     .limit(limit)
                     .map(e -> new NameCount(e.getKey(), e.getValue()))
                     .toList();
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
