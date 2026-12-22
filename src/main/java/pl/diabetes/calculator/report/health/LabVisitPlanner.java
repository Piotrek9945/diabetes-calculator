package pl.diabetes.calculator.report.health;

import com.fasterxml.jackson.annotation.JsonValue;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.Supplement;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Plans the next lab visit, so lab tests are recommended as one package and not one by one.
 * <ul>
 *     <li>last visit: the latest date of any lab result</li>
 *     <li>next visit: the earliest due date of the tracked lab tests (never done = today), but not earlier than
 *     {@link HealthRecordType#MIN_LAB_INTERVAL_MONTHS} after the last visit</li>
 *     <li>package: every tracked lab test that is never done or would be due before the visit after that one (next
 *     visit + {@link HealthRecordType#MIN_LAB_INTERVAL_MONTHS})</li>
 * </ul>
 * Tracked = offered by the lab form now (the latest weekly report's {@code checksToRecord}, the monthly report's
 * {@code testsToDo}), plus supplement checks: the lab of a supplement taken now is due
 * {@link #SUPPLEMENT_CHECK_MONTHS} after its start when it has no result since then. Each test keeps its own interval;
 * {@link HealthRecordType#MIN_LAB_INTERVAL_MONTHS} is only the shortest gap between two visits. Home measurements and
 * doctor exams are not part of it ({@link HealthRecordType.Kind}).
 */
public final class LabVisitPlanner {

    public enum VisitStatus {
        /** The visit date has come (something is overdue or never done). */
        NOW("teraz"),
        /** Within {@link PreventiveCareCalendar#DUE_SOON_DAYS}. */
        SOON("wkrótce"),
        PLANNED("zaplanowana"),
        /** No lab test is tracked. */
        NONE("brak badań laboratoryjnych do kontroli");

        private final String label;

        VisitStatus(String label) {
            this.label = label;
        }

        @JsonValue
        public String label() {
            return label;
        }
    }

    /** @param reason why it is in the package, in Polish */
    public record BundledTest(String type, String label, String lastDate, String dueDate, String reason) {
    }

    /** Dates are YYYY-MM-DD; {@code lastVisit} null without any lab result, {@code nextVisit} null for NONE. */
    public record LabVisit(String lastVisit, String nextVisit, VisitStatus status, List<BundledTest> tests) {
    }

    private LabVisitPlanner() {
    }

    /** A supplement's checking lab is due this many months after the start (vitamin D, ferritin: 2-3 months). */
    public static final int SUPPLEMENT_CHECK_MONTHS = 3;

    /** @param offeredChecks catalog codes the lab form offers now */
    public static LabVisit plan(List<HealthRecord> records, List<String> offeredChecks, LocalDate today) {
        return plan(records, offeredChecks, today, List.of());
    }

    /**
     * @param offeredChecks catalog codes the lab form offers now
     * @param supplements   supplement periods; active ones add their checking lab
     */
    public static LabVisit plan(List<HealthRecord> records, List<String> offeredChecks, LocalDate today,
                                List<Supplement> supplements) {
        Map<HealthRecordType, SupplementCheck> checks = supplementChecks(records, supplements);
        LocalDate lastVisit = records.stream()
                                     .filter(r -> r.getType() != null && r.getType()
                                                                          .isLab() && r.getDate() != null)
                                     .map(HealthRecord::getDate)
                                     .max(LocalDate::compareTo)
                                     .orElse(null);
        List<HealthRecordType> tracked = new ArrayList<>();
        for (HealthRecordType t : HealthRecordType.catalog()) {
            if (t.isLab() && (offeredChecks.contains(t.code()) || checks.containsKey(t))) {
                tracked.add(t);
            }
        }
        if (tracked.isEmpty()) {
            return new LabVisit(str(lastVisit), null, VisitStatus.NONE, List.of());
        }
        LocalDate earliest = null;
        for (HealthRecordType t : tracked) {
            LocalDate due = dueDate(t, records, checks);
            LocalDate d = due == null ? today : due;
            earliest = earliest == null || d.isBefore(earliest) ? d : earliest;
        }
        LocalDate next = earliest;
        if (lastVisit != null) {
            LocalDate floor = lastVisit.plusMonths(HealthRecordType.MIN_LAB_INTERVAL_MONTHS);
            next = floor.isAfter(next) ? floor : next;
        }
        LocalDate visit = next.isBefore(today) ? today : next;
        LocalDate following = visit.plusMonths(HealthRecordType.MIN_LAB_INTERVAL_MONTHS);

        List<BundledTest> tests = new ArrayList<>();
        for (HealthRecordType t : tracked) {
            LocalDate last = PreventiveCareCalendar.lastDate(t, records);
            LocalDate due = dueDate(t, records, checks);
            SupplementCheck check = checks.get(t);
            String reason;
            if (check != null && due != null && due.equals(check.due()) && due.isBefore(following)) {
                reason = "kontrola suplementacji: " + check.name() + " od " + check.since();
            } else if (due == null) {
                reason = "nigdy nie wykonane";
            } else if (due.isBefore(today)) {
                reason = "zaległe od " + due;
            } else if (!due.isAfter(visit)) {
                reason = "termin " + due;
            } else if (due.isBefore(following)) {
                reason = "termin " + due + " wypada przed kolejną wizytą";
            } else {
                continue;
            }
            tests.add(new BundledTest(t.name(), t.getLabel(), str(last), str(due), reason));
        }
        VisitStatus status = !visit.isAfter(today) ? VisitStatus.NOW
                : !visit.isAfter(today.plusDays(PreventiveCareCalendar.DUE_SOON_DAYS)) ? VisitStatus.SOON
                : VisitStatus.PLANNED;
        return new LabVisit(str(lastVisit), visit.toString(), status, tests);
    }

    /** "2027-03-10: HbA1c, cholesterol LDL" – one line for e-mails. */
    public static String describe(LabVisit v) {
        if (v.status() == VisitStatus.NONE) {
            return v.status()
                    .label();
        }
        return "%s (%s): %s".formatted(v.nextVisit(), v.status()
                                                      .label(), String.join(", ", v.tests()
                                                                                   .stream()
                                                                                   .map(BundledTest::label)
                                                                                   .toList()));
    }

    private record SupplementCheck(String name, LocalDate since, LocalDate due) {
    }

    /** Checking labs of active supplements without a result since the start, due 3 months after it. */
    private static Map<HealthRecordType, SupplementCheck> supplementChecks(List<HealthRecord> records,
                                                                         List<Supplement> supplements) {
        Map<HealthRecordType, SupplementCheck> result = new EnumMap<>(HealthRecordType.class);
        for (Supplement s : supplements) {
            if (!s.isActive() || s.getUntil() != null || s.getSince() == null
                    || Supplement.MEDICATION.equals(s.getKind())) {
                continue;
            }
            SupplementSafety.forName(s.getName())
                            .flatMap(n -> n.labs()
                                           .stream()
                                           .findFirst())
                            .map(HealthRecordType::valueOf)
                            .ifPresent(type -> {
                                LocalDate last = PreventiveCareCalendar.lastDate(type, records);
                                if (last != null && !last.isBefore(s.getSince()
                                                                    .plusMonths(SUPPLEMENT_CHECK_MONTHS)
                                                                    .minusWeeks(4))) {
                                    return; // checked after the start already: the normal interval applies
                                }
                                LocalDate due = s.getSince()
                                                 .plusMonths(SUPPLEMENT_CHECK_MONTHS);
                                SupplementCheck old = result.get(type);
                                if (old == null || due.isBefore(old.due())) {
                                    result.put(type, new SupplementCheck(s.getName(), s.getSince(), due));
                                }
                            });
        }
        return result;
    }

    private static LocalDate dueDate(HealthRecordType t, List<HealthRecord> records,
                                     Map<HealthRecordType, SupplementCheck> checks) {
        LocalDate last = PreventiveCareCalendar.lastDate(t, records);
        LocalDate due = last == null ? null : last.plusMonths(t.getIntervalMonths());
        SupplementCheck check = checks.get(t);
        if (check != null && (due == null || check.due()
                                                  .isBefore(due))) {
            return check.due();
        }
        return due;
    }

    private static String str(LocalDate d) {
        return d == null ? null : d.toString();
    }
}
