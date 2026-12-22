package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Check-up calendar: for every check the lab form offers now (picked by the latest weekly report, HbA1c always), the
 * last entry and the next due date ({@link HealthRecordType#getIntervalMonths()}). Only the existing catalog is used.
 * <p>
 * Status: no check never done or overdue → good; 1-2 → attention; 3 or more → concern.
 */
public final class PreventiveCareCalendar {

    static final int DUE_SOON_DAYS = 60;

    public enum DueStatus {
        NEVER("nigdy nie wpisane"),
        OVERDUE("zaległe"),
        DUE_SOON("wkrótce"),
        OK("aktualne");

        private final String label;

        DueStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record CheckDue(String type, String label, String lastDate, String dueDate, DueStatus status,
                           String frequency) {
    }

    public record Calendar(List<CheckDue> checks, int overdue, AreaStatus status) {
    }

    private PreventiveCareCalendar() {
    }

    public static Calendar analyze(HealthData data) {
        return analyze(data.records(), data.offeredChecks(), data.today());
    }

    /** @param offeredChecks catalog codes the lab form offers now ({@code BP} for blood pressure) */
    public static Calendar analyze(List<HealthRecord> records, List<String> offeredChecks, LocalDate today) {
        List<CheckDue> checks = new ArrayList<>();
        for (HealthRecordType t : HealthRecordType.catalog()) {
            if (t == HealthRecordType.BP_DIA || !offeredChecks.contains(t.code())) {
                continue;
            }
            checks.add(due(t, records, today));
        }
        int overdue = (int) checks.stream()
                                  .filter(c -> c.status() == DueStatus.NEVER || c.status() == DueStatus.OVERDUE)
                                  .count();
        AreaStatus status = overdue == 0 ? AreaStatus.GOOD : overdue <= 2 ? AreaStatus.ATTENTION : AreaStatus.CONCERN;
        return new Calendar(checks, overdue, status);
    }

    /**
     * Last entry, next due date ({@link HealthRecordType#getIntervalMonths()}) and status of one check. The one rule
     * for "overdue" used by the weekly and the monthly report.
     */
    public static CheckDue due(HealthRecordType t, List<HealthRecord> records, LocalDate today) {
        LocalDate last = lastDate(t, records);
        LocalDate due = last == null ? null : last.plusMonths(t.getIntervalMonths());
        String label = t == HealthRecordType.BP_SYS ? "ciśnienie tętnicze (u lekarza / wpis)" : t.getLabel();
        return new CheckDue(t.code(), label, last == null ? null : last.toString(),
                            due == null ? null : due.toString(), status(due, today), t.getFrequency());
    }

    /** NEVER without a due date, OVERDUE after it, DUE_SOON within {@link #DUE_SOON_DAYS}, else OK. */
    public static DueStatus status(LocalDate due, LocalDate today) {
        return due == null ? DueStatus.NEVER : due.isBefore(today) ? DueStatus.OVERDUE
                : !due.isAfter(today.plusDays(DUE_SOON_DAYS)) ? DueStatus.DUE_SOON : DueStatus.OK;
    }

    /** Date of the latest entry of {@code t}, null if never entered. */
    public static LocalDate lastDate(HealthRecordType t, List<HealthRecord> records) {
        return records.stream()
                      .filter(r -> r.getType() == t && r.getDate() != null)
                      .map(HealthRecord::getDate)
                      .max(Comparator.naturalOrder())
                      .orElse(null);
    }
}
