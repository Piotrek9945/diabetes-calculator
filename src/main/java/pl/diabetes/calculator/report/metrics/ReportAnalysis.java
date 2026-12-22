package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator.DayStats;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator.GlucoseEvent;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator.HourStats;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every number of one weekly report, computed in Java. The AI agent gets {@link #summary()} and asks for details
 * through tools; the e-mail shows the same numbers.
 *
 * @param profile      the profile at the period end (one moment), for the e-mail
 * @param agentProfile the whole profile for the agent: insulin, DIA, 24 hours
 * @param settings     basal/IC/target/ISF hints per hour from the last {@link ReportAnalyzer#SETTINGS_DAYS} days
 * @param meals        meal, food, composition and timing analysis of the whole history
 * @param weekMeals    outcomes of this week's meals
 * @param factors      day features vs glucose over the whole history
 * @param loop         AAPS autosens / used ISF vs profile (devicestatus)
 * @param wearable     watch data averages (Health Connect)
 * @param wbtCalibration meals with WBT before and after the current {@code wbt-ecarbs} rules, with a code signal
 * @param bolusCalibration the calculator's meal doses ({@code meal-bolus}) vs the meals' outcomes, with code signals
 * @param snackSignals the watch's snack signals of 28 days (approximate carbs), with code signals for their grams
 */
public record ReportAnalysis(String weekFrom, String weekTo, GlucoseMetrics week, GlucoseMetrics previousWeek,
                             List<GlucoseMetrics> trend, GlucoseMetrics history, List<DayStats> days,
                             List<HourStats> hourly, List<GlucoseEvent> events, Map<String, Object> profile,
                             Map<String, Object> agentProfile, List<String> profileSwitches, SettingsSignalsCalculator.SettingsSignals settings,
                             MealImpactAnalyzer.MealAnalysis meals, List<MealOutcome> weekMeals,
                             FactorAnalyzer.FactorAnalysis factors, RiskAssessmentCalculator.RiskAssessment risk,
                             DataCompletenessAnalyzer.DataCompleteness completeness,
                             List<ReportData.UserNote> weekNotes, LoopStateAnalyzer.LoopAnalysis loop,
                             WearableAnalyzer.WearableSummary wearable,
                             WbtCalibrationAnalyzer.WbtCalibration wbtCalibration,
                             BolusCalibrationAnalyzer.BolusCalibration bolusCalibration,
                             SnackSignalAnalyzer.SnackSignals snackSignals) {

    /** Food eaten during lows (left out of the meal statistics): count and grams this week and in the history. */
    private Map<String, Object> hypoTreatmentSummary() {
        List<MealImpactAnalyzer.HypoTreatment> all = meals.hypoTreatments();
        List<MealImpactAnalyzer.HypoTreatment> week = all.stream()
                                                         .filter(t -> t.time()
                                                                       .compareTo(weekFrom) >= 0)
                                                         .toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tydzien", week.size());
        m.put("tydzienGram", Math.round(week.stream()
                                            .mapToDouble(MealImpactAnalyzer.HypoTreatment::carbs)
                                            .sum()));
        m.put("historia", all.size());
        m.put("medianaGram", Stats.r1(Stats.median(all.stream()
                                                     .map(MealImpactAnalyzer.HypoTreatment::carbs)
                                                     .toList())));
        m.put("medianaBgPo1h", Stats.r1(Stats.median(all.stream()
                                                       .map(MealImpactAnalyzer.HypoTreatment::bgAfter1h)
                                                       .filter(java.util.Objects::nonNull)
                                                       .map(Integer::doubleValue)
                                                       .toList())));
        return m;
    }

    /** Compact overview for the first agent message and for storing with the report. */
    public Map<String, Object> summary() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("okres", weekFrom + " - " + weekTo);
        s.put("tydzien", week);
        s.put("poprzedniTydzien", previousWeek);
        s.put("trend4Tygodnie", trend.stream()
                                     .map(t -> Map.of("od", t.from(), "TIR", String.valueOf(t.inRangePct()),
                                                      "srednia", String.valueOf(t.mean()), "CV",
                                                      String.valueOf(t.cv()), "GMI", String.valueOf(t.gmi()), "TBR",
                                                      String.valueOf(sum(t.lowPct(), t.veryLowPct()))))
                                     .toList());
        s.put("historia", history);
        s.put("dni", days);
        s.put("glikemiaGodzinowoTydzien", hourly);
        s.put("zdarzeniaHipoHiper", events);
        Map<String, Object> profileHead = new LinkedHashMap<>(agentProfile);
        profileHead.remove("godziny"); // the hours are in ustawieniaGodzinowo
        s.put("profil", profileHead);
        s.put("zmianyProfilu", profileSwitches);
        s.put("ustawieniaGodzinowo", settings.hours());
        s.put("sygnalyUstawien", settings.signals());
        s.put("stanPetli", loopSummary());
        s.put("zjawiskoBrzasku", Map.of("medianaWzrostu3do7", String.valueOf(settings.dawnRise()), "nocy",
                                        settings.dawnNights()));
        s.put("podejrzaneProdukty", meals.foods()
                                         .stream()
                                         .filter(f -> !f.verdict()
                                                        .startsWith("zgodne") && !f.verdict()
                                                                                    .startsWith("za mało"))
                                         .limit(10)
                                         .toList());
        s.put("posilkiWgPory", meals.byWindow());
        s.put("posilkiWgWBT", meals.byFatProtein());
        s.put("wbtDoAaps", Map.of("reguly", wbtCalibration.rules(), "od", wbtCalibration.since(),
                                  "posilkowPoZmianie", wbtCalibration.mealsAfter() + " z " + wbtCalibration.minMeals(),
                                  "sygnal", wbtCalibration.signal(), "propozycja",
                                  wbtCalibration.suggestion() == null ? "brak" : wbtCalibration.suggestion(), "uzasadnienie",
                                  wbtCalibration.reason(), "dopasowanie", wbtCalibration.fit() == null ? "brak"
                                          : wbtCalibration.fit()
                                                          .note() + "; pewność: " + wbtCalibration.fit()
                                                                                                  .confidence()));
        s.put("dawkaDoPosilku", Map.of("reguly", bolusCalibration.rules(), "dawekW28Dni", bolusCalibration.doses(),
                                       "posilkowZDawka", bolusCalibration.meals(), "ruch",
                                       bolusCalibration.activity()
                                                       .signal() + " (" + bolusCalibration.activity()
                                                                                          .reason() + ")",
                                       "propozycje",
                                       bolusCalibration.suggestions()
                                                       .isEmpty() ? "brak" : bolusCalibration.suggestions()));
        if (snackSignals != null && snackSignals.count() > 0) {
            s.put("sygnalyPrzekasekZZegarka", Map.of("opis", "przybliżone węglowodany małych przekąsek wysłane z "
                                                             + "zegarka (stałe 5/10/20 g, notatka zaczyna się od "
                                                             + "„przekąska (sygnał z zegarka)”), 28 dni",
                                                     "liczba", snackSignals.count(), "wgGramow",
                                                     snackSignals.bySize(), "hipoW4hProcent",
                                                     snackSignals.hypoPct(), "blokiZPrzewagaSygnalow",
                                                     snackSignals.dominatedBlocks(), "medianaEfektywneDoWpisanych",
                                                     snackSignals.medianRatio() == null ? "brak"
                                                             : snackSignals.medianRatio(), "propozycje",
                                                     snackSignals.suggestions()
                                                                 .isEmpty() ? "brak" : snackSignals.suggestions()));
        }
        s.put("posilkiWgPreBolusa", meals.byPrebolus());
        s.put("podjadanie", meals.snacks());
        s.put("leczenieHipo", hypoTreatmentSummary());
        s.put("istotneCzynniki", factors.significant()
                                        .stream()
                                        .limit(15)
                                        .toList());
        s.put("dniDoAnalizyCzynnikow", factors.days());
        s.put("zegarek", wearable.hasData() ? Map.of("tydzien", wearable.week(), "poprzedniTydzien",
                                                     wearable.previousWeek(), "ostatnie28Dni", wearable.last28(),
                                                     "ostatniDzien", String.valueOf(wearable.lastDate()))
                : "brak danych z zegarka");
        s.put("ryzyko", risk);
        s.put("kompletnoscDanych", completeness);
        s.put("notatkiTygodnia", weekNotes.stream()
                                          .map(n -> n.time() + " [" + n.source() + "] " + n.text())
                                          .toList());
        return s;
    }

    /** Loop state without the per-day rows (those are in the get_loop_state tool). */
    private Object loopSummary() {
        if (loop.samples() == 0) {
            return "brak wyników pętli z devicestatus" + (loop.error() == null ? "" : " (" + loop.error() + ")");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("przebiegowPetli", loop.samples());
        m.put("dni", loop.days());
        m.put("dynamicIsf", loop.dynamicIsf());
        m.put("dynamicIsfOd", loop.dynamicIsfSince());
        m.put("autosensMediana", loop.sensitivityRatio());
        m.put("autosensP10P90", loop.ratioP10() + " - " + loop.ratioP90());
        m.put("procentOpornosc", loop.pctResistant());
        m.put("procentWrazliwosc", loop.pctSensitive());
        m.put("isfPetliDoProfilu", loop.isfToProfile());
        LoopStateAnalyzer.LoopInsulin in = loop.insulin();
        m.put("iobMediana", in.iob());
        m.put("iobP10P90", in.iobP10() + " - " + in.iobP90());
        m.put("iobBazaMediana", in.basalIob());
        m.put("procentIobBazaUjemne", in.pctBasalIobNegative());
        m.put("aktywnoscInsulinyUhMediana", in.activityPerHour());
        m.put("cobMedianaGdyPosilek", in.cob());
        m.put("procentCzasuZCob", in.pctCob());
        m.put("devMediana", in.deviation());
        m.put("devNaCzczoMediana", in.deviationFasting());
        m.put("procentDevDodatnieNaCzczo", in.pctDeviationPositive());
        m.put("procentZamknietaPetla", in.pctClosedLoop());
        m.put("statusyPetli", in.statuses());
        m.put("sygnaly", loop.signals());
        return m;
    }

    private static Double sum(Double a, Double b) {
        return a == null && b == null ? null : Stats.r1((a == null ? 0 : a) + (b == null ? 0 : b));
    }
}
