package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.report.metrics.GlucoseMetrics;

import java.util.List;

/**
 * All numbers of the monthly report, computed in Java (the agent only interprets them). Stored as JSON and sent to
 * the agent in its first message.
 *
 * @param scorecard  one tile per area, in display order
 * @param weekly     the weekly reports sent within the period
 * @param labVisit   the next lab visit with its package of lab tests ({@link LabVisitPlanner})
 * @param nutrition  diet pattern, supplements and their effect, earlier recommendations ({@link NutritionSummary})
 * @param dataNotes  what limits the picture (short watch history, missing data)
 */
public record HealthSummary(String label, String from, String to, int days, List<Area> scorecard,
                            GlucoseMetrics glucose, GlucoseMetrics previousGlucose, SleepAnalyzer.Sleep sleep,
                            RecoveryAnalyzer.Recovery recovery, ActivityAnalyzer.Activity activity,
                            BodyAnalyzer.Body body, BloodPressureAnalyzer.BloodPressure bloodPressure,
                            PreventiveCareCalendar.Calendar checks, WellbeingAnalyzer.Wellbeing wellbeing,
                            LabVisitPlanner.LabVisit labVisit,
                            List<WeeklyRef> weekly, NutritionSummary nutrition,
                            List<String> dataNotes) {

    /** A scorecard tile: area name, traffic light, one-line headline with the key number. */
    public record Area(String area, AreaStatus status, String headline) {
    }

    /** A weekly report of the period: date, status and its AI summary (null without AI). */
    public record WeeklyRef(String date, String status, String summary) {
    }
}
