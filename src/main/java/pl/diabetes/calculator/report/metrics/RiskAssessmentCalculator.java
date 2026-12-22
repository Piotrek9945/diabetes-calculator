package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.health.LabVisitPlanner;
import pl.diabetes.calculator.report.health.PreventiveCareCalendar;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Qualitative complication risk (niskie / umiarkowane / podwyższone) from CGM and the entered lab results. Rules, not
 * a validated risk engine:
 * <ul>
 *     <li>microvascular (eyes, kidneys, nerves): HbA1c or GMI &lt; 7% low, 7-8% moderate, &gt; 8% elevated; TIR &gt; 70% low,
 *     50-70% moderate, &lt; 50% elevated (each 10% TIR less goes with more retinopathy and microalbuminuria, Beck 2019);
 *     the worse of the two. Kidneys: eGFR &lt; 60 or UACR &ge; 30 mg/g means elevated (marker already present).</li>
 *     <li>cardiovascular: counts age &gt; 40, diabetes &gt; 20 years, LDL &ge; 100 mg/dl, blood pressure &ge; 130/80,
 *     smoking, eGFR &lt; 60 or UACR &ge; 30, HbA1c &gt; 8% (ADA Standards of Care 2026). 0 low, 1-2 moderate, 3+ elevated.</li>
 *     <li>severe hypoglycemia: time &lt; 54 &gt; 1% or LBGI &gt; 5 elevated; time &lt; 70 &gt; 4% or LBGI &gt; 2.5 moderate
 *     (consensus targets, Battelino 2019).</li>
 * </ul>
 * Due dates and statuses come from {@link PreventiveCareCalendar#due} (the same rule as the monthly report): overdue
 * after {@link HealthRecordType#getIntervalMonths()}, "wkrótce" within 60 days. Only core checks are "missing" when
 * never entered. Lab tests are also planned as one visit ({@link LabVisitPlanner}).
 */
public final class RiskAssessmentCalculator {

    public record Risk(String area, String level, List<String> reasons) {
    }

    /**
     * @param status    "zaległe" / "wkrótce" / "aktualne" ({@link PreventiveCareCalendar.DueStatus#label()})
     * @param qualifier "&gt;" or "&lt;" when the lab gave only a bound ({@code value} is the bound), else null
     */
    public record LabValue(String type, String label, Double value, String unit, String date, long ageMonths,
                           String dueDate, String status, boolean overdue, String qualifier) {
    }

    /** Mean of watch/home readings over the last 28 days ({@code days} = days with a reading). */
    public record HomeBloodPressure(int systolic, Integer diastolic, int days) {
        String text() {
            return "%d/%s (zegarek, średnia %d dni)".formatted(systolic, diastolic == null ? "?" : diastolic, days);
        }
    }

    /**
     * @param notDueChecks checks done recently enough (status "aktualne"): never recommend them
     * @param labVisit     the next lab visit with its package of lab tests
     * @param bloodPressureReadings the lab form's blood pressure readings of the last 28 days with their part of the day
     */
    public record RiskAssessment(List<Risk> risks, List<LabValue> latestResults, List<String> overdueChecks,
                                 List<String> missingChecks, List<String> notDueChecks,
                                 LabVisitPlanner.LabVisit labVisit, Integer age, Integer diabetesYears, Double gmi,
                                 Double hba1c, Double gmiMinusHba1c, Double gri, String griZone,
                                 List<String> consensusTargetsMissed,
                                 List<BloodPressureReadings.Reading> bloodPressureReadings) {
    }

    private RiskAssessmentCalculator() {
    }

    public static RiskAssessment assess(GlucoseMetrics cgm, List<HealthRecord> records,
                                        ReportProperties.Patient patient, LocalDate today) {
        return assess(cgm, records, patient, today, null);
    }

    /** @param homeBp watch blood pressure; used when no lab value of the last 18 months exists, else only shown */
    public static RiskAssessment assess(GlucoseMetrics cgm, List<HealthRecord> records,
                                        ReportProperties.Patient patient, LocalDate today, HomeBloodPressure homeBp) {
        return assess(cgm, records, patient, today, homeBp, HealthRecordType.defaultCodes());
    }

    /** @param offeredChecks catalog codes the lab form offers now; the lab visit plans only these */
    public static RiskAssessment assess(GlucoseMetrics cgm, List<HealthRecord> records,
                                        ReportProperties.Patient patient, LocalDate today, HomeBloodPressure homeBp,
                                        List<String> offeredChecks) {
        Map<HealthRecordType, HealthRecord> latest = new EnumMap<>(HealthRecordType.class);
        records.stream()
               .filter(r -> r.getType() != null && r.getDate() != null)
               .sorted(Comparator.comparing(HealthRecord::getDate)
                                 .thenComparing(HealthRecord::getCreatedAt,
                                                Comparator.nullsFirst(Comparator.naturalOrder())))
               .forEach(r -> latest.put(r.getType(), r));
        List<LabValue> labs = new ArrayList<>();
        List<String> overdue = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> notDue = new ArrayList<>();
        for (HealthRecordType type : HealthRecordType.catalog()) {
            HealthRecord r = latest.get(type);
            if (r == null) {
                if (type.isCore()) {
                    missing.add(type.getLabel());
                }
                continue;
            }
            long months = ChronoUnit.MONTHS.between(r.getDate(), today);
            PreventiveCareCalendar.CheckDue due = PreventiveCareCalendar.due(type, records, today);
            boolean late = due.status() == PreventiveCareCalendar.DueStatus.OVERDUE;
            if (late) {
                overdue.add("%s (ostatnio %s, termin minął %s)".formatted(type.getLabel(), r.getDate(),
                                                                           due.dueDate()));
            } else if (due.status() == PreventiveCareCalendar.DueStatus.OK) {
                notDue.add("%s (ostatnio %s, następne %s)".formatted(type.getLabel(), r.getDate(), due.dueDate()));
            }
            labs.add(new LabValue(type.name(), type.getLabel(), r.getValue(), r.getUnit() == null || r.getUnit()
                                                                                                    .isBlank()
                    ? type.getDefaultUnit() : r.getUnit(), r.getDate()
                                                         .toString(), months, due.dueDate(), due.status()
                                                                                                .label(), late,
                                  r.getQualifier()));
        }

        Integer age = patient.getBirthYear() == null ? null : today.getYear() - patient.getBirthYear();
        Integer years = patient.getDiagnosisYear() == null ? null : today.getYear() - patient.getDiagnosisYear();
        Double hba1c = value(latest, HealthRecordType.HBA1C, today, 6);
        Double gmi = cgm.gmi();
        Double glycemicMarker = hba1c != null ? hba1c : gmi;

        List<Risk> risks = new ArrayList<>();
        risks.add(microvascular("retinopatia (oczy)", glycemicMarker, hba1c != null, cgm.inRangePct(), List.of()));
        List<String> kidney = new ArrayList<>();
        Double egfr = value(latest, HealthRecordType.EGFR, today, 18);
        Double uacr = value(latest, HealthRecordType.UACR, today, 18);
        if (egfr != null && egfr < 60) {
            kidney.add("eGFR %.0f < 60".formatted(egfr));
        }
        if (uacr != null && uacr >= 30) {
            kidney.add("UACR %.0f mg/g ≥ 30".formatted(uacr));
        }
        risks.add(microvascular("nefropatia (nerki)", glycemicMarker, hba1c != null, cgm.inRangePct(), kidney));
        risks.add(microvascular("neuropatia (nerwy)", glycemicMarker, hba1c != null, cgm.inRangePct(), List.of()));
        risks.add(cardiovascular(latest, today, age, years, patient, hba1c, kidney, homeBp));
        risks.add(hypoglycemia(cgm));

        List<String> targets = new ArrayList<>();
        if (cgm.inRangePct() != null && cgm.inRangePct() < 70) {
            targets.add("TIR %.0f%% < 70%%".formatted(cgm.inRangePct()));
        }
        double below = nz(cgm.lowPct()) + nz(cgm.veryLowPct());
        if (cgm.hasData() && below >= 4) {
            targets.add("czas < 70: %.1f%% ≥ 4%%".formatted(below));
        }
        if (cgm.veryLowPct() != null && cgm.veryLowPct() >= 1) {
            targets.add("czas < 54: %.1f%% ≥ 1%%".formatted(cgm.veryLowPct()));
        }
        double above = nz(cgm.highPct()) + nz(cgm.veryHighPct());
        if (cgm.hasData() && above > 25) {
            targets.add("czas > 180: %.0f%% > 25%%".formatted(above));
        }
        if (cgm.veryHighPct() != null && cgm.veryHighPct() > 5) {
            targets.add("czas > 250: %.1f%% > 5%%".formatted(cgm.veryHighPct()));
        }
        if (cgm.cv() != null && cgm.cv() > 36) {
            targets.add("CV %.0f%% > 36%%".formatted(cgm.cv()));
        }
        return new RiskAssessment(risks, labs, overdue, missing, notDue,
                                  LabVisitPlanner.plan(records, offeredChecks, today), age, years, gmi, hba1c,
                                  hba1c == null || gmi == null ? null : Stats.r1(gmi - hba1c), cgm.gri(),
                                  cgm.griZone(), targets,
                                  BloodPressureReadings.of(records)
                                                       .stream()
                                                       .filter(r -> !LocalDate.parse(r.date())
                                                                              .isBefore(today.minusDays(27)))
                                                       .toList());
    }

    private static double nz(Double v) {
        return v == null ? 0 : v;
    }

    /** Latest value if not older than {@code maxMonths}. */
    private static Double value(Map<HealthRecordType, HealthRecord> latest, HealthRecordType type, LocalDate today,
                                int maxMonths) {
        HealthRecord r = latest.get(type);
        if (r == null || r.getValue() == null || ChronoUnit.MONTHS.between(r.getDate(), today) > maxMonths) {
            return null;
        }
        return r.getValue();
    }

    private static Risk microvascular(String area, Double a1c, boolean measured, Double tir, List<String> markers) {
        List<String> reasons = new ArrayList<>(markers);
        int level = markers.isEmpty() ? 0 : 2;
        if (a1c != null) {
            int l = a1c > 8 ? 2 : a1c >= 7 ? 1 : 0;
            level = Math.max(level, l);
            reasons.add("%s %.1f%%".formatted(measured ? "HbA1c" : "GMI", a1c));
        }
        if (tir != null) {
            int l = tir < 50 ? 2 : tir <= 70 ? 1 : 0;
            level = Math.max(level, l);
            reasons.add("TIR %.0f%%".formatted(tir));
        }
        if (a1c == null && tir == null) {
            return new Risk(area, "brak danych", List.of("brak CGM i HbA1c"));
        }
        return new Risk(area, levelName(level), reasons);
    }

    private static Risk cardiovascular(Map<HealthRecordType, HealthRecord> latest, LocalDate today, Integer age,
                                       Integer years, ReportProperties.Patient patient, Double hba1c,
                                       List<String> kidney, HomeBloodPressure homeBp) {
        Boolean smoker = patient.getSmoker();
        List<String> factors = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        if (age == null) {
            unknown.add("wiek");
        } else if (age > 40) {
            factors.add("wiek " + age);
        }
        if (years == null) {
            unknown.add("staż cukrzycy");
        } else if (years > 20) {
            factors.add("cukrzyca od " + years + " lat");
        }
        Double ldl = value(latest, HealthRecordType.LDL, today, 18);
        if (ldl == null) {
            unknown.add("LDL");
        } else if (ldl >= 100) {
            factors.add("LDL %.0f mg/dl".formatted(ldl));
        }
        Double sys = value(latest, HealthRecordType.BP_SYS, today, 18);
        Double dia = value(latest, HealthRecordType.BP_DIA, today, 18);
        boolean hypertension = patient.hasCondition("nadciśnien");
        String measured = sys == null ? null : "%.0f/%s".formatted(sys, dia == null ? "?" : "%.0f".formatted(dia));
        if (homeBp != null) {
            if (sys == null) {
                sys = (double) homeBp.systolic();
                dia = homeBp.diastolic() == null ? null : homeBp.diastolic()
                                                                .doubleValue();
                measured = homeBp.text();
            } else {
                measured = measured + ", " + homeBp.text();
            }
        }
        if (hypertension) {
            // a diagnosis counts once, whatever the last measurement
            factors.add("rozpoznane nadciśnienie tętnicze" + (measured == null ? " (brak pomiaru ciśnienia)"
                    : ", ostatni pomiar " + measured));
        } else if (sys == null) {
            unknown.add("ciśnienie");
        } else if (sys >= 130 || (dia != null && dia >= 80)) {
            factors.add("ciśnienie " + measured);
        }
        if (smoker == null) {
            unknown.add("palenie");
        } else if (smoker) {
            factors.add("palenie");
        }
        if (!kidney.isEmpty()) {
            factors.add("nerki: " + String.join(", ", kidney));
        }
        if (hba1c != null && hba1c > 8) {
            factors.add("HbA1c > 8%");
        }
        int level = factors.isEmpty() ? 0 : factors.size() <= 2 ? 1 : 2;
        List<String> reasons = new ArrayList<>(factors);
        if (patient.hasCondition("stłuszczen") || patient.hasCondition("masld")) {
            // associated with higher cardiovascular risk, not counted as a separate factor here
            reasons.add("współistnieje stłuszczenie wątroby (wiąże się z wyższym ryzykiem sercowo-naczyniowym)");
        }
        if (!unknown.isEmpty()) {
            reasons.add("nieznane: " + String.join(", ", unknown));
        }
        if (factors.isEmpty() && unknown.size() >= 3) {
            return new Risk("sercowo-naczyniowe", "brak danych", reasons);
        }
        return new Risk("sercowo-naczyniowe", levelName(level), reasons);
    }

    private static Risk hypoglycemia(GlucoseMetrics cgm) {
        if (!cgm.hasData()) {
            return new Risk("ciężka hipoglikemia", "brak danych", List.of());
        }
        double below = nz(cgm.lowPct()) + nz(cgm.veryLowPct());
        double lbgi = nz(cgm.lbgi());
        int level = nz(cgm.veryLowPct()) > 1 || lbgi > 5 ? 2 : below > 4 || lbgi > 2.5 ? 1 : 0;
        return new Risk("ciężka hipoglikemia", levelName(level),
                        List.of("<70: %.1f%%".formatted(below), "<54: %.1f%%".formatted(nz(cgm.veryLowPct())),
                                "LBGI %.1f".formatted(lbgi), "epizody hipo: " + cgm.hypoEvents()));
    }

    private static String levelName(int level) {
        return switch (level) {
            case 0 -> "niskie";
            case 1 -> "umiarkowane";
            default -> "podwyższone";
        };
    }
}
