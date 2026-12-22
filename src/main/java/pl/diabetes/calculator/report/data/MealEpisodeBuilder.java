package pl.diabetes.calculator.report.data;

import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Groups carb treatments into meals and adds the foods: from {@link MealHistory} (saved by the calculator, with
 * nutrients) when there are rows within {@link #HISTORY_MATCH} of the meal, otherwise the names from the Nightscout
 * note ({@code • 1 sztuka pizza}).
 */
public final class MealEpisodeBuilder {

    public static final long CLUSTER = 30 * 60_000L;
    static final long HISTORY_MATCH = 30 * 60_000L;
    static final long WBT_ATTACH = 3 * 3_600_000L;
    /**
     * {@code • 1 sztuka pizza}, {@code 0,5 sztuki kebab}, {@code 1 mała kromka chleb} (the size since 21.12.2026),
     * {@code 1 brak jednostki 📷 pierogi ruskie; Info od...}.
     */
    private static final Pattern NOTE_LINE = Pattern.compile(
            "^[\\s•·*\\-]*[\\d.,/½]+\\s+(?:(?:mał|duż)\\p{L}*\\s+)?(?:brak jednostki|\\S+)\\s+(.+)$");
    private static final Pattern BULLET = Pattern.compile("^[\\s•·*\\-]+");
    private static final Pattern USER_INFO = Pattern.compile(";\\s*Info od użytkownika:.*$");
    private static final String PHOTO = "📷"; // camera emoji in notes of photo-estimated meals

    private MealEpisodeBuilder() {
    }

    public static List<MealEpisode> build(List<Treatment> treatments, List<MealHistory> history, ZoneId zone) {
        List<Treatment> carbs = treatments.stream()
                                          .filter(t -> t.valid() && t.getDate() != null && t.getCarbs() != null
                                                  && t.getCarbs() > 0)
                                          .sorted(Comparator.comparingLong(Treatment::getDate))
                                          .toList();
        // The calculator logs each food's carbs at once and, about 30 min later, the meal's WBT as one extended-carbs
        // entry listing all foods ("• ..."). That entry belongs to the meal before it, not to a new meal.
        List<Treatment> starts = new ArrayList<>();
        List<Treatment> wbt = new ArrayList<>();
        for (Treatment t : carbs) {
            (isCalculatorWbt(t) ? wbt : starts).add(t);
        }
        List<MealHistory> usedHistory = new ArrayList<>();
        List<List<Treatment>> clusters = new ArrayList<>();
        int i = 0;
        while (i < starts.size()) {
            long start = starts.get(i)
                               .getDate();
            List<Treatment> cluster = new ArrayList<>();
            while (i < starts.size() && starts.get(i)
                                              .getDate() - start <= CLUSTER) {
                cluster.add(starts.get(i++));
            }
            clusters.add(cluster);
        }
        Treatment previousWbt = null;
        for (Treatment t : wbt) {
            if (previousWbt != null && t.getDate() - previousWbt.getDate() < WBT_ATTACH
                    && t.getCarbs().equals(previousWbt.getCarbs()) && java.util.Objects.equals(t.getNotes(),
                                                                                                previousWbt.getNotes())) {
                continue; // duplicate upload of the same WBT entry
            }
            previousWbt = t;
            List<Treatment> owner = null;
            for (List<Treatment> cluster : clusters) {
                long clusterStart = cluster.get(0)
                                           .getDate();
                if (clusterStart <= t.getDate() && t.getDate() - clusterStart <= WBT_ATTACH) {
                    owner = cluster; // the latest meal that started up to 3 h before
                }
            }
            if (owner == null) {
                List<Treatment> alone = new ArrayList<>();
                alone.add(t);
                clusters.add(alone);
            } else {
                owner.add(t);
            }
        }
        clusters.sort(Comparator.comparingLong(c -> c.get(0)
                                                     .getDate()));
        List<MealEpisode> meals = new ArrayList<>();
        for (List<Treatment> cluster : clusters) {
            meals.add(toMeal(cluster.get(0)
                                    .getDate(), cluster, history, usedHistory, zone));
        }
        return meals;
    }

    static boolean isCalculatorWbt(Treatment t) {
        return t.durationMillis() > 0 && t.getNotes() != null && t.getNotes()
                                                                  .trim()
                                                                  .startsWith("•");
    }

    private static MealEpisode toMeal(long start, List<Treatment> cluster, List<MealHistory> history,
                                      List<MealHistory> usedHistory, ZoneId zone) {
        double immediate = 0;
        double extended = 0;
        double extendedMinutes = 0;
        double extendedDelay = 0;
        double unknown = 0;
        StringBuilder notes = new StringBuilder();
        boolean calculator = false;
        for (Treatment t : cluster) {
            if (t.durationMillis() > 0) {
                extended += t.getCarbs();
                extendedMinutes = Math.max(extendedMinutes, t.durationMillis() / 60_000.0);
                extendedDelay = Math.max(extendedDelay, (t.getDate() - start) / 60_000.0);
            } else {
                immediate += t.getCarbs();
                if (t.getNotes() == null || fromNote(t.getNotes()).isEmpty()) {
                    unknown += t.getCarbs(); // AAPS entry or "dodany ręcznie": carbs without a food name
                }
            }
            if (t.getNotes() != null && !t.getNotes()
                                          .isBlank() && notes.indexOf(t.getNotes()) < 0) {
                notes.append(notes.isEmpty() ? "" : "\n")
                     .append(t.getNotes());
            }
            calculator |= "diabetes-calculator".equals(t.getApp()) || "ha".equals(t.getEnteredBy());
        }
        String note = notes.toString();
        List<FoodPortion> foods = fromHistory(start, history, usedHistory);
        if (foods.isEmpty()) {
            foods = fromNote(note);
        }
        String source = note.contains(PHOTO) ? "zdjęcie" : calculator ? "kalkulator" : "AAPS";
        return new MealEpisode(start, immediate, extended, extendedMinutes, unknown, foods, source, note,
                               extendedDelay);
    }

    private static List<FoodPortion> fromHistory(long start, List<MealHistory> history,
                                                 List<MealHistory> usedHistory) {
        List<FoodPortion> foods = new ArrayList<>();
        for (MealHistory h : history) {
            if (h.instant() == null || h.getFoodItem() == null || h.getFoodItem()
                                                                   .getName() == null || usedHistory.contains(h)) {
                continue;
            }
            long time = h.instant()
                         .toEpochMilli();
            if (Math.abs(time - start) <= HISTORY_MATCH) {
                usedHistory.add(h);
                foods.add(toPortion(h));
            }
        }
        return foods;
    }

    static FoodPortion toPortion(MealHistory h) {
        FoodItem item = h.getFoodItem();
        // the size (small 0.8, big 1.2) is in the row's carbs and WBT already, not in the food's fat, protein, kcal
        double multiplier = item.getPortion() == null || item.getPortion() == 0 || h.getCount() == null ? Double.NaN
                : h.getCount() / item.getPortion()
                  * SingleFoodQueryResult.getCountMultiplier(h.getCountModifierOrNormal());
        return new FoodPortion(item.getName(), FoodPortion.key(item.getName()),
                               h.getCalculatedCarbsInGrams() == null ? null : h.getCalculatedCarbsInGrams()
                                                                                .doubleValue(),
                               h.getCalculatedFatProteinCarbsInGrams() == null ? null
                                       : h.getCalculatedFatProteinCarbsInGrams()
                                          .doubleValue(),
                               scaled(item.getFat(), multiplier), scaled(item.getProtein(), multiplier),
                               scaled(item.getEnergy(), multiplier), item.getGi(),
                               FoodPortion.category(item.getCategory(), item.getSubcategory()));
    }

    private static Double scaled(Integer value, double multiplier) {
        return value == null || Double.isNaN(multiplier) ? null : value * multiplier;
    }

    static List<FoodPortion> fromNote(String note) {
        Map<String, FoodPortion> foods = new LinkedHashMap<>();
        for (String line : note.split("\\R")) {
            String clean = line.trim();
            if (clean.isEmpty() || ExtendedCarbsPlan.isNoteLine(clean)) {
                continue;
            }
            Matcher m = NOTE_LINE.matcher(clean);
            // Custom meals are stored without the count and unit ("• 📷 pierogi"), so only strip the bullet then.
            String raw = m.matches() ? m.group(1) : BULLET.matcher(clean).replaceFirst("");
            String name = USER_INFO.matcher(raw.replace(PHOTO, ""))
                                   .replaceAll("")
                                   .trim();
            if (name.length() < 2 || name.equalsIgnoreCase("dodany ręcznie")) {
                continue;
            }
            String key = FoodPortion.key(name);
            foods.putIfAbsent(key, new FoodPortion(name, key, null, null, null, null, null, null));
        }
        return new ArrayList<>(foods.values());
    }

    public static ZonedDateTime local(long time, ZoneId zone) {
        return java.time.Instant.ofEpochMilli(time)
                                .atZone(zone);
    }
}
