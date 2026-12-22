package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.helpers.NumberUtil;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.model.response.DayStatistic;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.MealEpisodeBuilder;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Energy and carbs per day for the web "Statystyki" table. Meals come from Nightscout carb treatments (the source of
 * truth: carbs entered directly in AndroidAPS never reach {@code meal_history}), grouped like the reports do
 * ({@link MealEpisodeBuilder}); calculator meals get their foods' energy from {@code meal_history}.
 */
@Service
@RequiredArgsConstructor
public class DayStatisticsService {

    /** Days before today in the table and in the average. */
    static final int DAYS = 7;

    private final NightscoutReadClient nightscout;
    private final MealHistoryRepository mealHistoryRepository;
    private final ReportProperties properties;
    private final WbtEcarbsProperties wbtEcarbs;

    /** Today, the 7 days before, and the average of those 7 days that have meals. */
    public List<DayStatistic> lastDays() {
        ZoneId zone = properties.zoneId();
        Instant now = Instant.now();
        LocalDate today = LocalDate.now(zone);
        Instant from = today.minusDays(DAYS)
                            .atStartOfDay(zone)
                            .toInstant();
        List<Treatment> treatments = nightscout.getTreatments(from, now);
        List<MealHistory> history = mealHistoryRepository.findAllByDateBetween(
                LocalDateTime.ofInstant(from.minusSeconds(3600), ZoneId.systemDefault()),
                LocalDateTime.ofInstant(now.plusSeconds(3600), ZoneId.systemDefault())); // +1 h: the hour repeated in October
        return statistics(MealEpisodeBuilder.build(treatments, history, zone), zone, today,
                          at -> wbtEcarbs.kcalPerGram(at, zone));
    }

    static List<DayStatistic> statistics(List<MealEpisode> meals, ZoneId zone, LocalDate today) {
        return statistics(meals, zone, today, at -> WbtEcarbsProperties.FULL_KCAL_PER_GRAM);
    }

    /**
     * @param kcalPerExtendedGram kcal one gram of extended carbs (WBT) stands for at that time: 10 at 100%, more since
     *                            only a part of the WBT goes to AAPS ({@link WbtEcarbsProperties}); not used when
     *                            the WBT entry's note has the full WBT
     */
    static List<DayStatistic> statistics(List<MealEpisode> meals, ZoneId zone, LocalDate today,
                                         ToDoubleFunction<Instant> kcalPerExtendedGram) {
        List<DayStatistic> result = new ArrayList<>();
        for (int i = 0; i <= DAYS; i++) {
            LocalDate day = today.minusDays(i);
            DayStatistic s = day(meals, zone, day, kcalPerExtendedGram);
            s.setName(i == 0 ? "dziś" : day.toString());
            s.setDate(day.toString());
            result.add(s);
        }
        result.add(average(result.subList(1, result.size())));
        return result;
    }

    static DayStatistic day(List<MealEpisode> meals, ZoneId zone, LocalDate day,
                            ToDoubleFunction<Instant> kcalPerExtendedGram) {
        double energy = 0;
        double carbs = 0;
        double wbt = 0;
        double unknown = 0;
        int count = 0;
        boolean lowerBound = false;
        for (MealEpisode m : meals) {
            if (!Instant.ofEpochMilli(m.start())
                        .atZone(zone)
                        .toLocalDate()
                        .equals(day)) {
                continue;
            }
            count++;
            carbs += m.immediateCarbs();
            wbt += m.extendedCarbs();
            unknown += m.unknownCarbs();
            energy += energy(m, kcalPerExtendedGram);
            lowerBound |= isEnergyLowerBound(m);
        }
        DayStatistic s = new DayStatistic();
        s.setEnergy(NumberUtil.roundToInt(energy));
        s.setCarbs(NumberUtil.roundToInt(carbs));
        s.setWbtCarbs(NumberUtil.roundToInt(wbt));
        s.setCarbsWithoutComposition(NumberUtil.roundToInt(unknown));
        s.setMeals(count);
        s.setEnergyLowerBound(lowerBound);
        return s;
    }

    /** kcal of one meal: its foods' energy, else carbs × 4 plus the WBT's kcal. */
    static double energy(MealEpisode m, ToDoubleFunction<Instant> kcalPerExtendedGram) {
        Double foods = m.energy();
        if (foods != null) {
            return foods;
        }
        java.util.OptionalDouble noteWbt = m.noteWbt();
        return m.immediateCarbs() * 4 + (noteWbt.isPresent()
                ? noteWbt.getAsDouble() * 100
                : m.extendedCarbs() * kcalPerExtendedGram.applyAsDouble(Instant.ofEpochMilli(m.start())));
    }

    /** True when the meal's kcal are only carbs × 4 (fat and protein unknown). */
    static boolean isEnergyLowerBound(MealEpisode m) {
        return m.energy() == null && m.unknownCarbs() > 0 && m.extendedCarbs() == 0;
    }

    /** One food of a meal in the day list; carbs and kcal of the eaten amount, null when unknown. */
    public record DayMealFood(String name, Integer carbs, Integer energy) {
    }

    /**
     * One meal of the day list ("Statystyki" → a day): local start time "HH:mm", where it was entered
     * ({@code kalkulator}, {@code zdjęcie}, {@code AAPS}), carbs eaten at once, kcal (a lower bound when
     * {@code energyLowerBound}), carbs without a food name and the foods.
     */
    public record DayMeal(String time, String source, int carbs, int energy, boolean energyLowerBound,
                          int carbsWithoutComposition, List<DayMealFood> foods) {
    }

    /** The meals of one local day from Nightscout, in the order they were eaten. */
    public List<DayMeal> mealsOfDay(LocalDate day) {
        ZoneId zone = properties.zoneId();
        Instant from = day.atStartOfDay(zone)
                          .toInstant();
        // a late meal's WBT entry comes up to an hour later, maybe after midnight: fetch more so it joins its meal
        Instant to = day.plusDays(1)
                        .atStartOfDay(zone)
                        .toInstant()
                        .plusSeconds(3 * 3600);
        Instant now = Instant.now();
        if (to.isAfter(now)) {
            to = now;
        }
        if (!from.isBefore(to)) {
            return List.of();
        }
        List<Treatment> treatments = nightscout.getTreatments(from, to);
        List<MealHistory> history = mealHistoryRepository.findAllByDateBetween(
                LocalDateTime.ofInstant(from.minusSeconds(3600), ZoneId.systemDefault()),
                LocalDateTime.ofInstant(to.plusSeconds(3600), ZoneId.systemDefault()));
        return mealsOfDay(MealEpisodeBuilder.build(treatments, history, zone), zone, day,
                          at -> wbtEcarbs.kcalPerGram(at, zone));
    }

    static List<DayMeal> mealsOfDay(List<MealEpisode> meals, ZoneId zone, LocalDate day,
                                    ToDoubleFunction<Instant> kcalPerExtendedGram) {
        java.time.format.DateTimeFormatter hhmm = java.time.format.DateTimeFormatter.ofPattern("HH:mm");
        return meals.stream()
                    .filter(m -> Instant.ofEpochMilli(m.start())
                                        .atZone(zone)
                                        .toLocalDate()
                                        .equals(day))
                    .sorted(java.util.Comparator.comparingLong(MealEpisode::start))
                    .map(m -> new DayMeal(
                            Instant.ofEpochMilli(m.start())
                                   .atZone(zone)
                                   .format(hhmm),
                            m.source(),
                            NumberUtil.roundToInt(m.immediateCarbs()),
                            NumberUtil.roundToInt(energy(m, kcalPerExtendedGram)),
                            isEnergyLowerBound(m),
                            NumberUtil.roundToInt(m.unknownCarbs()),
                            m.foods()
                             .stream()
                             .map(f -> new DayMealFood(f.name(),
                                                       f.carbs() == null ? null : NumberUtil.roundToInt(f.carbs()),
                                                       f.energy() == null ? null : NumberUtil.roundToInt(f.energy())))
                             .toList()))
                    .toList();
    }

    /** Average of the days with at least one meal: a day with nothing logged is missing data, not 0 kcal. */
    static DayStatistic average(List<DayStatistic> days) {
        List<DayStatistic> withMeals = days.stream()
                                           .filter(d -> d.getMeals() > 0)
                                           .toList();
        DayStatistic s = new DayStatistic();
        s.setName("śr. z ostatnich %d dni".formatted(DAYS));
        s.setDays(withMeals.size());
        if (withMeals.isEmpty()) {
            return s;
        }
        int n = withMeals.size();
        s.setEnergy(NumberUtil.roundToInt(withMeals.stream()
                                                   .mapToInt(DayStatistic::getEnergy)
                                                   .sum() / (double) n));
        s.setCarbs(NumberUtil.roundToInt(withMeals.stream()
                                                  .mapToInt(DayStatistic::getCarbs)
                                                  .sum() / (double) n));
        s.setWbtCarbs(NumberUtil.roundToInt(withMeals.stream()
                                                     .mapToInt(DayStatistic::getWbtCarbs)
                                                     .sum() / (double) n));
        s.setCarbsWithoutComposition(NumberUtil.roundToInt(withMeals.stream()
                                                                    .mapToInt(DayStatistic::getCarbsWithoutComposition)
                                                                    .sum() / (double) n));
        s.setMeals(NumberUtil.roundToInt(withMeals.stream()
                                                  .mapToInt(DayStatistic::getMeals)
                                                  .sum() / (double) n));
        s.setEnergyLowerBound(withMeals.stream()
                                       .anyMatch(DayStatistic::isEnergyLowerBound));
        return s;
    }
}
