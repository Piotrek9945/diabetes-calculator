package pl.diabetes.calculator.report;

import pl.diabetes.calculator.report.health.AreaStatus;
import pl.diabetes.calculator.report.health.HealthAnalysis;
import pl.diabetes.calculator.report.health.HealthSummary;
import pl.diabetes.calculator.report.health.LabVisitPlanner;
import pl.diabetes.calculator.report.metrics.GlucoseMetrics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static pl.diabetes.calculator.report.ReportHtmlRenderer.GREY;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.TD;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.TH;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.esc;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.fmt;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.list;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.section;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.str;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.table;

/** HTML e-mail of the monthly health report (inline CSS, all text escaped, no images). */
public final class MonthlyHealthRenderer {

    private MonthlyHealthRenderer() {
    }

    /** "Przegląd zdrowia listopad 2026: 🟢 3 · 🟡 2 · 🔴 1". */
    public static String subject(HealthSummary s) {
        Map<AreaStatus, Integer> counts = new HashMap<>();
        s.scorecard()
         .forEach(a -> counts.merge(a.status(), 1, Integer::sum));
        List<String> parts = new ArrayList<>();
        for (AreaStatus st : List.of(AreaStatus.GOOD, AreaStatus.ATTENTION, AreaStatus.CONCERN)) {
            if (counts.containsKey(st)) {
                parts.add(st.icon() + " " + counts.get(st));
            }
        }
        return "Przegląd zdrowia %s: %s".formatted(s.label(), String.join(" · ", parts));
    }

    public static String render(HealthSummary s, HealthAnalysis ai, String aiError, Double costUsd) {
        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"></head>")
         .append("<body style=\"font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#212121;max-width:1040px;margin:auto;\">");
        h.append("<h2 style=\"margin-bottom:4px;\">Przegląd zdrowia – ")
         .append(esc(s.label()))
         .append("</h2><div style=\"color:" + GREY + ";\">")
         .append(esc(s.from() + " – " + s.to()))
         .append(" (")
         .append(s.days())
         .append(" dni). Raporty tygodniowe w tym okresie: ")
         .append(s.weekly()
                  .size())
         .append(".</div>");

        String missing = ai == null ? "brak informacji – analiza AI niedostępna" : null;
        if (ai != null) {
            section(h, "Podsumowanie");
            h.append("<p style=\"font-size:15px;line-height:1.5;\">")
             .append(esc(ai.summary()))
             .append("</p>");
        } else {
            h.append("<p style=\"background:#fff3e0;padding:8px;border-left:4px solid #ef6c00;\">Analiza AI niedostępna: ")
             .append(esc(aiError == null ? "wyłączona" : aiError))
             .append(". Komentarze, zalecenia, postępy, powiązania i lekcja miesiąca powstają tylko z analizą AI – ")
             .append("poniżej same liczby.</p>");
        }

        scorecard(h, s, ai);
        if (ai != null && ai.actions() != null && !ai.actions()
                                                     .isEmpty()) {
            list(h, "Co zrobić w tym miesiącu", ai.actions()
                                                  .stream()
                                                  .map(a -> a.action() + " – " + a.why())
                                                  .toList());
        }
        progress(h, ai, missing);
        connections(h, ai, missing);
        lessons(h, ai, missing);
        // with an analysis, aiError is why only its nutrition part is missing
        NutritionRenderer.render(h, s, ai, ai == null ? null : aiError);
        glucose(h, s);
        sleep(h, s);
        recovery(h, s);
        activity(h, s);
        body(h, s);
        bloodPressure(h, s);
        checks(h, s);
        weekly(h, s, ai);
        if (ai != null) {
            list(h, "Tematy do omówienia z lekarzem", ai.doctorTopics());
            list(h, "Pytania do Ciebie", ai.questionsForUser());
            if (ai.questionsForUser() != null && !ai.questionsForUser()
                                                    .isEmpty()) {
                note(h, "Odpowiedz w aplikacji kalkulatora: kafelek „Pytania z raportu 💬”. Odpowiedzi trafią do "
                        + "następnego przeglądu zdrowia.");
            }
            if (ai.dataGaps() != null && !ai.dataGaps()
                                            .isEmpty()) {
                list(h, "Braki danych", ai.dataGaps()
                                          .stream()
                                          .map(g -> g.gap() + " – " + g.how())
                                          .toList());
            }
        }
        list(h, "Ograniczenia danych", s.dataNotes());
        h.append("<hr style=\"margin-top:24px;\"><p style=\"font-size:12px;color:" + GREY + ";\">")
         .append("Raport wygenerowany automatycznie z danych Nightscout, kalkulatora, zegarka (Health Connect) i ")
         .append("wpisanych wyników badań. Liczby i statusy policzył kod; wszystkie opisy, zalecenia, powiązania i lekcję ")
         .append("miesiąca napisał model AI na podstawie tych liczb i poprzednich raportów. ")
         .append("Limity dawek suplementów sprawdził kod (EFSA). To nie jest porada lekarska.");
        if (costUsd != null) {
            h.append(String.format(Locale.ROOT, " Koszt analizy AI: $%.3f.", costUsd));
        }
        h.append("</p></body></html>");
        return h.toString();
    }

    private static void scorecard(StringBuilder h, HealthSummary s, HealthAnalysis ai) {
        section(h, "Obszary");
        Map<String, HealthAnalysis.AreaComment> comments = new HashMap<>();
        if (ai != null && ai.areaComments() != null) {
            ai.areaComments()
              .forEach(c -> comments.put(c.area(), c));
        }
        h.append("<table style=\"border-collapse:collapse;width:100%;font-size:13px;margin:4px 0;\"><tr>")
         .append("<th style=\"" + TH + "\"></th><th style=\"" + TH + "\">Obszar</th><th style=\"" + TH
                         + "\">Wynik</th><th style=\"" + TH + "\">Komentarz</th><th style=\"" + TH
                         + "\">Zalecenia i wskazówki</th></tr>");
        for (HealthSummary.Area a : s.scorecard()) {
            HealthAnalysis.AreaComment c = comments.get(a.area());
            h.append("<tr><td style=\"" + TD + "font-size:18px;\" title=\"")
             .append(esc(a.status()
                          .label()))
             .append("\">")
             .append(a.status()
                      .icon())
             .append("</td><td style=\"" + TD + "\"><b>")
             .append(esc(a.area()))
             .append("</b><div style=\"font-size:11px;color:" + GREY + ";\">")
             .append(esc(a.status()
                          .label()))
             .append("</div></td><td style=\"" + TD + "\">")
             .append(esc(a.headline()))
             .append("</td>");
            aiCell(h, c == null ? null : c.comment(), "");
            aiCell(h, c == null ? null : c.advice(), "background:#f1f8e9;");
            h.append("</tr>");
        }
        h.append("</table>");
    }

    private static void aiCell(StringBuilder h, String text, String style) {
        if (text == null || text.isBlank()) {
            h.append("<td style=\"" + TD + "color:" + GREY + ";\">brak informacji</td>");
        } else {
            h.append("<td style=\"" + TD + style + "\">")
             .append(esc(text))
             .append("</td>");
        }
    }

    private static void progress(StringBuilder h, HealthAnalysis ai, String missing) {
        section(h, "Postępy względem poprzednich raportów");
        if (ai == null) {
            note(h, missing);
            return;
        }
        if (ai.progress() == null || ai.progress()
                                       .isEmpty()) {
            note(h, "Brak informacji.");
            return;
        }
        table(h, List.of("", "Temat", "Wcześniej", "Teraz"), ai.progress(),
              p -> List.of(ReportHtmlRenderer.verdictIcon(p.verdict()) + " " + nz(p.verdict()), nz(p.topic()), nz(p.before()),
                           nz(p.now())));
    }

    private static void connections(StringBuilder h, HealthAnalysis ai, String missing) {
        section(h, "Jak to się łączy");
        if (ai == null) {
            note(h, missing);
            return;
        }
        if (ai.connections() == null || ai.connections()
                                          .isEmpty()) {
            note(h, "Brak informacji – za mało danych, by sprawdzić powiązania między obszarami.");
            return;
        }
        table(h, List.of("Powiązanie", "Dane", "Siła"), ai.connections(),
              c -> List.of(nz(c.finding()), nz(c.evidence()), nz(c.confidence())));
        note(h, "Powiązanie w danych nie oznacza, że jedno powoduje drugie.");
    }

    private static void lessons(StringBuilder h, HealthAnalysis ai, String missing) {
        if (ai == null) {
            section(h, "Lekcja miesiąca");
            note(h, missing);
            return;
        }
        if (ai.lessons() == null) {
            return;
        }
        for (HealthAnalysis.Lesson l : ai.lessons()) {
            section(h, "Lekcja miesiąca: " + nz(l.title()));
            if (l.whyNow() != null && !l.whyNow()
                                        .isBlank()) {
                h.append("<p style=\"font-style:italic;color:" + GREY + ";margin:4px 0;\">")
                 .append(esc(l.whyNow()))
                 .append("</p>");
            }
            if (l.paragraphs() != null) {
                l.paragraphs()
                 .forEach(p -> h.append("<p style=\"line-height:1.55;margin:6px 0;\">")
                                .append(esc(p))
                                .append("</p>"));
            }
            if (l.tips() != null && !l.tips()
                                      .isEmpty()) {
                h.append("<div style=\"margin-top:6px;\"><b>Wskazówki:</b></div>");
                ReportHtmlRenderer.bullets(h, l.tips());
            }
        }
    }

    private static void glucose(StringBuilder h, HealthSummary s) {
        section(h, "Cukrzyca (CGM)");
        GlucoseMetrics c = s.glucose();
        GlucoseMetrics p = s.previousGlucose();
        if (!c.hasData()) {
            note(h, "Brak danych CGM w tym okresie.");
            return;
        }
        List<List<String>> rows = List.of(
                List.of("TIR 70-180", fmt(c.inRangePct(), "%.0f%%"), fmt(p.inRangePct(), "%.0f%%")),
                List.of("Poniżej 70", fmt(sum(c.lowPct(), c.veryLowPct()), "%.1f%%"),
                        fmt(sum(p.lowPct(), p.veryLowPct()), "%.1f%%")),
                List.of("Poniżej 54", fmt(c.veryLowPct(), "%.1f%%"), fmt(p.veryLowPct(), "%.1f%%")),
                List.of("Powyżej 180", fmt(sum(c.highPct(), c.veryHighPct()), "%.0f%%"),
                        fmt(sum(p.highPct(), p.veryHighPct()), "%.0f%%")),
                List.of("Średnia mg/dl", fmt(c.mean(), "%.0f"), fmt(p.mean(), "%.0f")),
                List.of("GMI", fmt(c.gmi(), "%.1f%%"), fmt(p.gmi(), "%.1f%%")),
                List.of("CV", fmt(c.cv(), "%.0f%%"), fmt(p.cv(), "%.0f%%")),
                List.of("GRI (strefa A-E)", gri(c), gri(p)),
                List.of("Epizody hipo <70 / <54 / hiper >250", c.hypoEvents() + " / " + c.severeHypoEvents() + " / "
                        + c.hyperEvents(), p.hasData() ? p.hypoEvents() + " / " + p.severeHypoEvents() + " / "
                        + p.hyperEvents() : "–"),
                List.of("Insulina U/dobę", fmt(c.insulinPerDay(), "%.1f"), fmt(p.insulinPerDay(), "%.1f")),
                List.of("Pokrycie CGM", fmt(c.coveragePct(), "%.0f%%"), fmt(p.coveragePct(), "%.0f%%")));
        table(h, List.of("", "Ten okres", "Poprzedni"), rows, r -> r);
    }

    private static void sleep(StringBuilder h, HealthSummary s) {
        section(h, "Sen");
        var x = s.sleep();
        if (x.nights() == 0) {
            note(h, "Brak danych o śnie z zegarka.");
            return;
        }
        table(h, List.of("", ""), List.of(
                List.of("Noce z danymi", String.valueOf(x.nights())),
                List.of("Średnio snu (poprzedni okres)", fmt(x.hours(), "%.1f h") + " (" + fmt(x.previousHours(),
                                                                                                "%.1f h") + ")"),
                List.of("Noce krótsze niż 6 h", x.shortNightsPct() == null ? "–" : x.shortNightsPct() + "%"),
                List.of("Wynik snu Samsung (poprzedni okres)", x.sleepScore() == null ? "–"
                        : x.sleepScore() + " (" + str(x.previousSleepScore()) + ")"),
                List.of("Zaśnięcie (± odchylenie) / pobudka", (x.bedtime() == null ? "–" : x.bedtime())
                        + (x.bedtimeSdMin() == null ? "" : " (±" + x.bedtimeSdMin() + " min)") + " / "
                        + (x.wakeTime() == null ? "–" : x.wakeTime())),
                List.of("Pobudka w weekend vs dni robocze", x.weekendWakeShift() == null ? "–"
                        : (x.weekendWakeShift() >= 0 ? "+" : "") + x.weekendWakeShift() + " min"),
                List.of("Sen głęboki / REM", str(x.deepMinutes()) + " min (" + fmt(x.deepPct(), "%.0f%%") + ") / "
                        + str(x.remMinutes()) + " min (" + fmt(x.remPct(), "%.0f%%") + ")"),
                List.of("Czuwanie w nocy", x.awakeMinutes() == null ? "–" : x.awakeMinutes() + " min"),
                List.of("SpO2 w nocy (najniższa, noce)", x.spo2Avg() == null ? "brak pomiarów"
                        : fmt(x.spo2Avg(), "%.1f%%") + " (" + fmt(x.spo2Min(), "%.0f%%") + ", " + x.spo2Nights() + ")"),
                List.of("Noce z hipoglikemią (sen w te noce)", x.hypoNights() + (x.hoursOnHypoNights() == null ? ""
                        : " (" + fmt(x.hoursOnHypoNights(), "%.1f h") + ")"))), r -> r);
    }

    private static void recovery(StringBuilder h, HealthSummary s) {
        section(h, "Regeneracja");
        var x = s.recovery();
        table(h, List.of("", ""), List.of(
                List.of("Tętno spoczynkowe (poprzedni okres)", str(x.restingHeartRate()) + " ("
                        + str(x.previousRestingHeartRate()) + ")"),
                List.of("Twoja norma (mediana historii)", x.baselineRestingHeartRate() == null
                        ? "za mało dni" : String.valueOf(x.baselineRestingHeartRate())),
                List.of("Dni z tętnem spoczynkowym", String.valueOf(x.restingDays())),
                List.of("Wynik energii Samsung (poprzedni okres, norma)", x.energyScore() == null ? "–"
                        : x.energyScore() + " (" + str(x.previousEnergyScore()) + ", " + str(x.baselineEnergyScore())
                        + ")"),
                List.of("Autosens (mediana)", fmt(x.autosensMedian(), "%.2f"))), r -> r);
        if (!x.warningDays()
              .isEmpty()) {
            list(h, "Dni z sygnałem możliwej infekcji / przeciążenia", x.warningDays());
        }
    }

    private static void activity(StringBuilder h, HealthSummary s) {
        section(h, "Aktywność");
        var x = s.activity();
        if (x.days() == 0) {
            note(h, "Brak danych o aktywności z zegarka.");
            return;
        }
        table(h, List.of("", ""), List.of(
                List.of("Dni z zegarkiem", String.valueOf(x.days())),
                List.of("Kroki / dzień (poprzedni okres)", str(x.steps()) + " (" + str(x.previousSteps()) + ")"),
                List.of("Ruch min / tydzień (cel WHO 150-300)", str(x.exerciseMinPerWeek()) + " ("
                        + str(x.previousExerciseMinPerWeek()) + ")"),
                List.of("Aktywne dni (30+ min ruchu lub 8000+ kroków)", String.valueOf(x.activeDays())),
                List.of("Dystans km / dzień", fmt(x.distanceKm(), "%.1f")),
                List.of("Czas aktywności min / dzień (poprzedni okres)", x.activeMinutes() == null ? "–"
                        : x.activeMinutes() + " (" + str(x.previousActiveMinutes()) + ")"),
                List.of("Kalorie aktywne / wszystkie kcal / dzień", str(x.activeCalories()) + " / "
                        + str(x.caloriesTotal())),
                List.of("Piętra / dzień", str(x.floors()))), r -> r);
    }

    private static void body(StringBuilder h, HealthSummary s) {
        section(h, "Ciało i energia");
        var x = s.body();
        table(h, List.of("", ""), List.of(
                List.of("Masa ciała (poprzedni okres)", fmt(x.weightKg(), "%.1f kg") + " (" + fmt(x.previousWeightKg(),
                                                                                                  "%.1f kg") + ")"),
                List.of("Zmiana w okresie (ważenia)", fmt(x.weightChangeKg(), "%+.1f kg") + " (" + x.weighings() + ")"),
                List.of("BMI", fmt(x.bmi(), "%.1f")),
                List.of("Tkanka tłuszczowa", fmt(x.bodyFatPct(), "%.1f%%")),
                List.of("Obwód talii", x.waistCm() == null ? "brak wpisu" : fmt(x.waistCm(), "%.0f cm") + " ("
                        + x.waistDate() + ")"),
                List.of("Energia z posiłków z kalkulatora", x.kcalPerDay() == null ? "–"
                        : x.kcalPerDay() + " kcal/dzień (" + x.mealDays() + " dni)"),
                List.of("Białko", x.proteinGPerDay() == null ? "–" : fmt(x.proteinGPerDay(), "%.0f g/dzień")
                        + (x.proteinPerKg() == null ? "" : " (" + fmt(x.proteinPerKg(), "%.2f g/kg") + ")"))), r -> r);
        note(h, "Energia i białko tylko z posiłków z pełnym składem z kalkulatora – zaniżone, jeśli nie wszystko "
                + "jest logowane.");
    }

    private static void bloodPressure(StringBuilder h, HealthSummary s) {
        section(h, "Ciśnienie (pomiary domowe)");
        var x = s.bloodPressure();
        if (x.systolic() == null) {
            note(h, x.hypertensionDiagnosed() ? "Brak pomiarów w tym okresie, a masz rozpoznane nadciśnienie – "
                    + "zalecane 2× w tygodniu, rano i wieczorem (kafelek „Wyniki badań”)."
                    : "Brak pomiarów w tym okresie.");
            return;
        }
        table(h, List.of("", ""), List.of(
                List.of("Średnio (poprzedni okres)", x.systolic() + "/" + str(x.diastolic()) + " ("
                        + (x.previousSystolic() == null ? "–" : x.previousSystolic() + "/" + str(x.previousDiastolic()))
                        + ")"),
                List.of("Dni z pomiarem", x.days() + (x.protocol() == null ? "" : " – " + x.protocol())),
                List.of("Klasyfikacja (ESC 2024, pomiary domowe)", x.category()),
                List.of("Cel przy cukrzycy", "skurczowe 120-129, jeśli dobrze tolerowane")), r -> r);
        if (!x.partsOfDay()
              .isEmpty()) {
            table(h, List.of("Pora dnia", "Średnio", "Pomiarów"), x.partsOfDay(),
                  p -> List.of(p.partOfDay(), p.systolic() + "/" + str(p.diastolic()), String.valueOf(p.readings())));
        }
        if (!x.measurements()
              .isEmpty()) {
            table(h, List.of("Data", "Pora dnia", "Ciśnienie"), x.measurements(),
                  m -> List.of(m.date(), m.partOfDay() == null ? "–" : m.partOfDay(),
                               m.systolic() + "/" + str(m.diastolic())));
        }
    }

    private static void checks(StringBuilder h, HealthSummary s) {
        section(h, "Badania kontrolne");
        table(h, List.of("Badanie", "Ostatnio", "Następne", "Status", "Jak często"), s.checks()
                                                                                       .checks(),
              c -> List.of(c.label(), c.lastDate() == null ? "–" : c.lastDate(),
                           c.dueDate() == null ? "teraz" : c.dueDate(), c.status()
                                                                         .label(), c.frequency()));
        if (s.labVisit() != null) {
            note(h, "Następna wizyta w laboratorium (badania w jednym pakiecie, najwyżej co 6 miesięcy): "
                    + LabVisitPlanner.describe(s.labVisit()));
        }
    }

    private static void weekly(StringBuilder h, HealthSummary s, HealthAnalysis ai) {
        section(h, "Raporty tygodniowe w tym okresie");
        if (s.weekly()
             .isEmpty()) {
            note(h, "Brak wysłanych raportów tygodniowych w tym okresie.");
        } else {
            table(h, List.of("Data", "Podsumowanie"), s.weekly(),
                  w -> List.of(w.date(), w.summary() == null ? "(bez analizy AI)" : w.summary()));
        }
        if (ai != null && ai.weeklyConsistency() != null && !ai.weeklyConsistency()
                                                               .isBlank()) {
            h.append("<p style=\"line-height:1.5;\">")
             .append(esc(ai.weeklyConsistency()))
             .append("</p>");
        }
    }

    private static void note(StringBuilder h, String text) {
        h.append("<div style=\"font-size:12px;color:" + GREY + ";\">")
         .append(esc(text))
         .append("</div>");
    }

    private static String nz(String text) {
        return text == null ? "" : text;
    }

    private static String gri(GlucoseMetrics g) {
        return g.gri() == null ? "–" : fmt(g.gri(), "%.0f") + (g.griZone() == null ? "" : " (" + g.griZone() + ")");
    }

    private static Double sum(Double a, Double b) {
        return a == null && b == null ? null : (a == null ? 0 : a) + (b == null ? 0 : b);
    }
}
