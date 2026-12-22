package pl.diabetes.calculator.report.health;

import com.fasterxml.jackson.databind.ObjectMapper;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.metrics.GlucoseMetrics;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Builds the {@link HealthSummary}: every area analyzer, the glucose month and the scorecard. */
public final class HealthAnalyzer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private HealthAnalyzer() {
    }

    public static HealthSummary analyze(HealthData data) {
        HealthPeriod p = data.period();
        var zone = data.report()
                       .zone();
        GlucoseMetrics glucose = GlucoseMetricsCalculator.metrics(data.report(), p.start(zone)
                                                                                  .toEpochMilli(), p.end(zone)
                                                                                                    .toEpochMilli());
        GlucoseMetrics previous = GlucoseMetricsCalculator.metrics(data.report(), p.previous()
                                                                                   .start(zone)
                                                                                   .toEpochMilli(), p.previous()
                                                                                                     .end(zone)
                                                                                                     .toEpochMilli());
        var sleep = SleepAnalyzer.analyze(data);
        var recovery = RecoveryAnalyzer.analyze(data);
        var activity = ActivityAnalyzer.analyze(data);
        var body = BodyAnalyzer.analyze(data);
        var bp = BloodPressureAnalyzer.analyze(data);
        var checks = PreventiveCareCalendar.analyze(data);
        var wellbeing = WellbeingAnalyzer.analyze(data);

        List<HealthSummary.Area> scorecard = List.of(
                new HealthSummary.Area("Cukrzyca", glucoseStatus(glucose), glucose.hasData()
                        ? f("TIR %.0f%%, poniżej 70: %.1f%%, GMI %.1f%%", glucose.inRangePct(),
                            sum(glucose.lowPct(), glucose.veryLowPct()), glucose.gmi())
                        : "brak danych CGM"),
                new HealthSummary.Area("Sen", sleep.status(), sleep.hours() == null ? "brak danych z zegarka"
                        : f("śr. %.1f h, zaśnięcie %s", sleep.hours(), sleep.bedtime() == null ? "–"
                                : sleep.bedtime() + (sleep.bedtimeSdMin() == null ? "" : " ±" + sleep.bedtimeSdMin()
                                                                                              + " min"))),
                new HealthSummary.Area("Regeneracja", recovery.status(), recovery.restingHeartRate() == null
                        ? "brak tętna spoczynkowego"
                        : f("tętno spoczynkowe %d%s, sygnały infekcji: %d", recovery.restingHeartRate(),
                            recovery.baselineRestingHeartRate() == null ? ""
                                    : " (norma " + recovery.baselineRestingHeartRate() + ")",
                            recovery.warningDays()
                                    .size())),
                new HealthSummary.Area("Aktywność", activity.status(), activity.days() == 0 ? "brak danych z zegarka"
                        : f("%s kroków/dzień, ruch %s min/tydz. (cel 150)", n(activity.steps()),
                            n(activity.exerciseMinPerWeek()))),
                new HealthSummary.Area("Ciało", body.status(), body.weightKg() == null ? "brak pomiaru masy"
                        : f("%.1f kg%s%s", body.weightKg(), body.weightChangeKg() == null ? ""
                                    : f(" (%+.1f kg)", body.weightChangeKg()),
                            body.bodyFatPct() == null ? "" : f(", tkanka tłuszczowa %.1f%%", body.bodyFatPct()))),
                new HealthSummary.Area("Ciśnienie", bp.status(), bp.systolic() == null
                        ? (bp.hypertensionDiagnosed() ? "brak pomiarów przy nadciśnieniu" : "brak pomiarów")
                        : f("śr. %d/%s z %d dni – %s%s", bp.systolic(), bp.diastolic() == null ? "?"
                                    : bp.diastolic(), bp.days(), bp.category(),
                            bp.days() < BloodPressureAnalyzer.MIN_DAYS ? " (orientacyjnie)" : "")),
                new HealthSummary.Area("Badania", checks.status(), checks.overdue() == 0 ? "wszystkie aktualne"
                        : f("zaległe lub nigdy nie wpisane: %d", checks.overdue())),
                new HealthSummary.Area("Samopoczucie", wellbeing.status(), wellbeing.weeks() == 0
                        ? "ankieta niewypełniona"
                        : f("WHO-5 śr. %d (%d tyg.), stres %.0f/10%s", wellbeing.who5Mean(), wellbeing.weeks(),
                            wellbeing.stressMean(), wellbeing.indicative() ? " (orientacyjnie)" : "")));

        List<HealthSummary.WeeklyRef> weekly = data.weeklyInPeriod()
                                                   .stream()
                                                   .map(HealthAnalyzer::weeklyRef)
                                                   .toList();
        NutritionSummary nutrition = NutritionSummary.analyze(data);
        return new HealthSummary(p.label(), p.from()
                                             .toString(), p.to()
                                                           .toString(), p.days(), scorecard, glucose, previous,
                                 sleep, recovery, activity, body, bp, checks, wellbeing,
                                 LabVisitPlanner.plan(data.records(), data.offeredChecks(), data.today(),
                                                      data.supplements()), weekly, nutrition,
                                 dataNotes(data, glucose, nutrition));
    }

    static AreaStatus glucoseStatus(GlucoseMetrics g) {
        if (!g.hasData() || g.inRangePct() == null) {
            return AreaStatus.NO_DATA;
        }
        double tbr = sum(g.lowPct(), g.veryLowPct());
        double veryLow = g.veryLowPct() == null ? 0 : g.veryLowPct();
        if (g.inRangePct() < 50 || tbr > 8 || veryLow > 2) {
            return AreaStatus.CONCERN;
        }
        if (g.inRangePct() < 70 || tbr > 4 || veryLow > 1) {
            return AreaStatus.ATTENTION;
        }
        return AreaStatus.GOOD;
    }

    private static List<String> dataNotes(HealthData data, GlucoseMetrics glucose, NutritionSummary nutrition) {
        List<String> notes = new ArrayList<>();
        List<WearableDaily> watch = data.wearableIn(data.period());
        if (watch.isEmpty()) {
            notes.add("Brak danych z zegarka w tym okresie.");
        } else if (watch.size() < data.period()
                                      .days() / 2) {
            notes.add("Dane z zegarka tylko z %d z %d dni (od %s)".formatted(watch.size(), data.period()
                                                                                             .days(), watch.get(0)
                                                                                                           .getDate()));
        }
        if (glucose.coveragePct() != null && glucose.coveragePct() < 70) {
            notes.add("Pokrycie CGM tylko %.0f%% okresu.".formatted(glucose.coveragePct()));
        }
        notes.add("HRV, temperatura skóry i częstość oddechu: Samsung Health nie przekazuje ich do Health Connect.");
        if (data.patient()
                .getHeightCm() == null) {
            notes.add("BMI niepoliczone: brak wzrostu (report.patient.height-cm).");
        }
        int wellbeingWeeks = WellbeingAnalyzer.inPeriod(data)
                                              .size();
        if (wellbeingWeeks < 2) {
            notes.add("Ankieta samopoczucia wypełniona w %d tygodniach okresu – ocena samopoczucia orientacyjna."
                              .formatted(wellbeingWeeks));
        }
        if (!"wysoka".equals(nutrition.foodPatterns()
                                      .confidence())) {
            notes.add("Wzorzec diety z logów posiłków: pewność %s (%s%% posiłków z nazwami produktów, %d dni)."
                              .formatted(nutrition.foodPatterns()
                                                  .confidence(), nutrition.foodPatterns()
                                                                          .coveragePct(), nutrition.foodPatterns()
                                                                                                   .daysWithMeals()));
        }
        return notes;
    }

    private static HealthSummary.WeeklyRef weeklyRef(WeeklyReport r) {
        String summary = null;
        try {
            if (r.getAnalysisJson() != null) {
                summary = MAPPER.readTree(r.getAnalysisJson())
                                .path("summary")
                                .asText(null);
            }
        } catch (Exception ignored) {
            // a broken JSON only loses the summary
        }
        return new HealthSummary.WeeklyRef(r.getReportDate() == null ? null : r.getReportDate()
                                                                                .toString(), String.valueOf(
                r.getStatus()), summary);
    }

    private static String n(Integer value) {
        return value == null ? "–" : String.valueOf(value);
    }

    private static double sum(Double a, Double b) {
        return (a == null ? 0 : a) + (b == null ? 0 : b);
    }

    private static String f(String format, Object... args) {
        return String.format(Locale.forLanguageTag("pl"), format, args);
    }
}
