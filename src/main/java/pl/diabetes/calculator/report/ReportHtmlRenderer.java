package pl.diabetes.calculator.report;

import pl.diabetes.calculator.report.agent.AiAnalysis;
import pl.diabetes.calculator.report.health.LabVisitPlanner;
import pl.diabetes.calculator.report.metrics.FactorAnalyzer;
import pl.diabetes.calculator.report.metrics.GlucoseMetrics;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator;
import pl.diabetes.calculator.report.metrics.MealImpactAnalyzer;
import pl.diabetes.calculator.report.metrics.BolusCalibrationAnalyzer;
import pl.diabetes.calculator.report.metrics.SnackSignalAnalyzer;
import pl.diabetes.calculator.report.metrics.EcarbsModelFitter;
import pl.diabetes.calculator.report.metrics.WbtCalibrationAnalyzer;
import pl.diabetes.calculator.report.metrics.ReportAnalysis;
import pl.diabetes.calculator.report.metrics.RiskAssessmentCalculator;
import pl.diabetes.calculator.report.metrics.WearableAnalyzer;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * The report e-mail as HTML with inline CSS (mail clients ignore style sheets). The chart is an {@code <img>} with the
 * given source: {@code cid:profile} in the mail, a data URI in the preview.
 */
public final class ReportHtmlRenderer {

    static final String GREEN = "#2e7d32";
    static final String RED = "#c62828";
    static final String GREY = "#757575";
    static final String TD = "padding:4px 8px;border-bottom:1px solid #eee;";
    static final String TH = "padding:4px 8px;border-bottom:2px solid #ccc;text-align:left;background:#fafafa;";

    private ReportHtmlRenderer() {
    }

    public static String subject(ReportAnalysis a) {
        GlucoseMetrics w = a.week();
        GlucoseMetrics p = a.previousWeek();
        String tir = w.inRangePct() == null ? "brak danych" : "TIR %.0f%%".formatted(w.inRangePct());
        if (w.inRangePct() != null && p.inRangePct() != null) {
            double d = w.inRangePct() - p.inRangePct();
            tir += Math.abs(d) < 0.5 ? " (→)" : " (%s%.0f)".formatted(d > 0 ? "↑" : "↓", Math.abs(d));
        }
        return "Raport glikemii %s – %s: %s".formatted(a.weekFrom(), a.weekTo(), tir);
    }

    public static String render(ReportAnalysis a, AiAnalysis ai, String aiError, Double costUsd, String chartSrc) {
        return render(a, ai, aiError, costUsd, chartSrc, null);
    }

    /** @param update a newer AndroidAPS release than the user's, or null; shown right under the header */
    public static String render(ReportAnalysis a, AiAnalysis ai, String aiError, Double costUsd, String chartSrc,
                                AapsReleaseChecker.Update update) {
        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"></head>")
         .append("<body style=\"font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#212121;max-width:1040px;margin:auto;\">");
        h.append("<h2 style=\"margin-bottom:4px;\">Raport glikemii ")
         .append(esc(a.weekFrom()))
         .append(" – ")
         .append(esc(a.weekTo()))
         .append("</h2>");
        h.append("<div style=\"color:" + GREY + ";\">Dane z ")
         .append(a.completeness()
                  .historyDaysAvailable())
         .append(" dni historii. Pokrycie CGM w tygodniu: ")
         .append(fmt(a.week()
                      .coveragePct(), "%.0f%%"))
         .append("</div>");

        aapsUpdate(h, update, ai);
        if (ai != null) {
            weeklyChange(h, ai.weeklyChange());
            section(h, "Podsumowanie");
            h.append("<p style=\"font-size:15px;line-height:1.5;\">")
             .append(esc(ai.summary()))
             .append("</p>");
            actions(h, ai);
            progress(h, ai);
        } else {
            h.append("<p style=\"background:#fff3e0;padding:8px;border-left:4px solid #ef6c00;\">Analiza AI niedostępna: ")
             .append(esc(aiError == null ? "wyłączona" : aiError))
             .append(". Poniżej same statystyki.</p>");
        }

        tiles(h, a);
        rangeBar(h, a.week());
        section(h, "Profil dobowy (7 dni)");
        h.append("<img src=\"")
         .append(esc(chartSrc))
         .append("\" alt=\"Profil dobowy\" style=\"width:100%;max-width:1000px;\">");

        trend(h, a.trend());
        days(h, a.days());
        settings(h, a, ai);
        meals(h, a, ai);
        timing(h, a, ai);
        factors(h, a, ai);
        watch(h, a);
        risk(h, a, ai);
        gaps(h, a, ai);
        if (ai != null) {
            list(h, "Wskazówki dietetyczne", ai.dietTips());
            list(h, "Inne wskazówki", ai.lifestyleTips());
            list(h, "Obserwacje", ai.observations());
            list(h, "Pytania do Ciebie", ai.questionsForUser());
            if (ai.questionsForUser() != null && !ai.questionsForUser()
                                                    .isEmpty()) {
                h.append("<div style=\"font-size:12px;color:" + GREY + ";\">Odpowiedz w aplikacji kalkulatora: "
                                 + "kafelek „Pytania z raportu 💬”. Odpowiedzi trafią do następnego raportu.</div>");
            }
        }
        h.append("<hr style=\"margin-top:24px;\"><p style=\"font-size:12px;color:" + GREY + ";\">")
         .append("Raport wygenerowany automatycznie z danych Nightscout, kalkulatora i lokalizatora wkłuć. ")
         .append("Liczby policzył kod; opisy i wskazówki napisał model AI. To nie jest porada lekarska: zmiany ")
         .append("ustawień pompy i leczenia konsultuj z diabetologiem.");
        if (costUsd != null) {
            h.append(String.format(Locale.ROOT, " Koszt analizy AI: $%.3f.", costUsd));
        }
        h.append("</p></body></html>");
        return h.toString();
    }

    /** "Nowa wersja AndroidAPS": the fact (from the code) and, when the AI ran, what to change after updating. */
    static void aapsUpdate(StringBuilder h, AapsReleaseChecker.Update update, AiAnalysis ai) {
        if (update == null) {
            return;
        }
        h.append("<div style=\"margin-top:12px;padding:10px 12px;line-height:1.5;background:#fffde7;"
                         + "border-left:4px solid #f9a825;\"><div style=\"font-size:16px;\"><b>Nowa wersja AndroidAPS: ")
         .append(esc(update.latest()))
         .append("</b> (masz ")
         .append(esc(update.current()))
         .append(")</div>");
        String advice = ai == null ? null : ai.aapsUpdate();
        if (advice != null && !advice.isBlank()) {
            h.append("<div>")
             .append(esc(advice))
             .append("</div>");
        } else {
            h.append("<div style=\"color:" + GREY + ";\">Analiza zmian niedostępna, sprawdź notatki wydania.</div>");
        }
        h.append("<div style=\"font-size:12px;\"><a href=\"")
          .append(esc(AapsReleaseChecker.RELEASE_NOTES_URL))
          .append("\">Notatki wydań</a>");
        if (update.releaseUrl() != null && !update.releaseUrl()
                                                   .isBlank()) {
            h.append(" · <a href=\"")
             .append(esc(update.releaseUrl()))
             .append("\">Wydanie na GitHubie</a>");
        }
        h.append("</div></div>");
    }

    /** "Zmiana w ustawieniach na ten tydzień": the one change chosen for this week, first in the e-mail. */
    static void weeklyChange(StringBuilder h, AiAnalysis.WeeklyChange c) {
        if (c == null) {
            return;
        }
        section(h, "Zmiana w ustawieniach na ten tydzień");
        boolean change = c.isChange();
        h.append("<div style=\"padding:10px 12px;line-height:1.5;background:")
         .append(change ? "#e3f2fd" : "#f5f5f5")
         .append(";border-left:4px solid ")
         .append(change ? "#1565c0" : "#9e9e9e")
         .append(";\">");
        if (change) {
            h.append("<div style=\"font-size:16px;\"><b>")
             .append(esc(c.area()))
             .append(": ")
             .append(esc(c.change()))
             .append("</b></div><div>Gdzie: ")
             .append(esc(c.setting()))
             .append("</div>");
        } else {
            h.append("<div style=\"font-size:16px;\"><b>Bez zmian w tym tygodniu</b></div><div>")
             .append(esc(c.change()))
             .append("</div>");
        }
        if (c.why() != null && !c.why()
                                 .isBlank()) {
            h.append("<div style=\"font-size:13px;color:" + GREY + ";\">Dlaczego: ")
             .append(esc(c.why()))
             .append("</div>");
        }
        if (change && c.howToCheck() != null && !c.howToCheck()
                                                  .isBlank()) {
            h.append("<div style=\"font-size:13px;color:" + GREY + ";\">Jak sprawdzimy: ")
             .append(esc(c.howToCheck()))
             .append("</div>");
        }
        h.append("</div>");
    }

    /** "Co zrobić w tym tygodniu": the at most 3 actions, highlighted, right after the summary. */
    private static void actions(StringBuilder h, AiAnalysis ai) {
        if (ai.actions() == null || ai.actions()
                                      .isEmpty()) {
            return;
        }
        section(h, "Co zrobić w tym tygodniu");
        h.append("<ol style=\"margin:4px 0;padding:8px 8px 8px 28px;line-height:1.5;background:#f1f8e9;"
                         + "border-left:4px solid #558b2f;\">");
        for (AiAnalysis.Action a : ai.actions()) {
            h.append("<li style=\"margin-bottom:4px;\"><b>")
             .append(esc(a.action()))
             .append("</b>");
            if (a.why() != null && !a.why()
                                     .isBlank()) {
                h.append("<div style=\"font-size:12px;color:" + GREY + ";\">")
                 .append(esc(a.why()))
                 .append("</div>");
            }
            h.append("</li>");
        }
        h.append("</ol>");
    }

    private static void progress(StringBuilder h, AiAnalysis ai) {
        if (ai.progress() == null || ai.progress()
                                       .isEmpty()) {
            return;
        }
        section(h, "Postępy względem poprzednich raportów");
        table(h, List.of("", "Temat", "Wcześniej", "Teraz"), ai.progress(),
              p -> List.of(verdictIcon(p.verdict()) + " " + (p.verdict() == null ? "" : p.verdict()),
                           p.topic() == null ? "" : p.topic(), p.before() == null ? "" : p.before(),
                           p.now() == null ? "" : p.now()));
    }

    /** Arrow of a progress verdict (lepiej / bez zmian / gorzej / brak danych), shared with the monthly report. */
    static String verdictIcon(String verdict) {
        return switch (verdict == null ? "" : verdict) {
            case "lepiej" -> "⬆️";
            case "gorzej" -> "⬇️";
            case "bez zmian" -> "➡️";
            default -> "❔";
        };
    }

    private static void tiles(StringBuilder h, ReportAnalysis a) {
        GlucoseMetrics w = a.week();
        GlucoseMetrics p = a.previousWeek();
        h.append("<table style=\"border-collapse:separate;border-spacing:6px;margin-top:10px;\"><tr>");
        tile(h, "TIR 70-180", w.inRangePct(), p.inRangePct(), "%.0f%%", true);
        tile(h, "Poniżej 70", sum(w.lowPct(), w.veryLowPct()), sum(p.lowPct(), p.veryLowPct()), "%.1f%%", false);
        tile(h, "Powyżej 180", sum(w.highPct(), w.veryHighPct()), sum(p.highPct(), p.veryHighPct()), "%.0f%%",
             false);
        tile(h, "Średnia", w.mean(), p.mean(), "%.0f", false);
        tile(h, "GMI", w.gmi(), p.gmi(), "%.1f%%", false);
        tile(h, "CV", w.cv(), p.cv(), "%.0f%%", false);
        tile(h, "GRI", w.gri(), p.gri(), "%.0f", false);
        tile(h, "Insulina/dobę", w.insulinPerDay(), p.insulinPerDay(), "%.1f U", null);
        tile(h, "Węglowodany/dobę", w.carbsPerDay(), p.carbsPerDay(), "%.0f g", null);
        h.append("</tr></table>");
        h.append("<div style=\"color:" + GREY + ";font-size:12px;\">Strzałka: zmiana względem poprzedniego tygodnia "
                         + "(zielona = lepiej). Epizody: hipo <70 ")
         .append(w.hypoEvents())
         .append(", hipo <54 (poziom 2) ")
         .append(w.severeHypoEvents())
         .append(", hiper (>250) ")
         .append(w.hyperEvents())
         .append(". TITR 70-140: ")
         .append(fmt(w.tightRangePct(), "%.0f%%"))
         .append(", strefa GRI ")
         .append(esc(w.griZone()))
         .append(".</div>");
    }

    private static void tile(StringBuilder h, String label, Double value, Double previous, String format,
                             Boolean higherIsBetter) {
        h.append("<td style=\"background:#f5f5f5;border-radius:6px;padding:8px 12px;min-width:80px;\">")
         .append("<div style=\"font-size:12px;color:" + GREY + ";\">")
         .append(esc(label))
         .append("</div><div style=\"font-size:20px;font-weight:bold;\">")
         .append(fmt(value, format))
         .append("</div>");
        if (value != null && previous != null) {
            double d = value - previous;
            String color = higherIsBetter == null || Math.abs(d) < 0.05 ? GREY
                    : (d > 0) == higherIsBetter ? GREEN : RED;
            h.append("<div style=\"font-size:12px;color:")
             .append(color)
             .append(";\">")
             .append(Math.abs(d) < 0.05 ? "→ " : d > 0 ? "↑ " : "↓ ")
             .append(fmt(Math.abs(d), format.replace("%.0f", "%.1f")))
             .append("</div>");
        }
        h.append("</td>");
    }

    private static void rangeBar(StringBuilder h, GlucoseMetrics w) {
        if (!w.hasData()) {
            return;
        }
        h.append("<table style=\"width:100%;border-collapse:collapse;margin-top:10px;font-size:11px;color:#fff;\"><tr>");
        bar(h, w.veryLowPct(), "#b71c1c", "<54");
        bar(h, w.lowPct(), "#e53935", "54-69");
        bar(h, w.inRangePct(), "#43a047", "70-180");
        bar(h, w.highPct(), "#fbc02d", "181-250");
        bar(h, w.veryHighPct(), "#ef6c00", ">250");
        h.append("</tr></table>");
    }

    private static void bar(StringBuilder h, Double pct, String color, String label) {
        if (pct == null || pct <= 0) {
            return;
        }
        h.append("<td style=\"background:")
         .append(color)
         .append(";width:")
         .append(String.format(Locale.ROOT, "%.1f", Math.max(pct, 3)))
         .append("%;padding:4px;text-align:center;white-space:nowrap;\">")
         .append(pct >= 6 ? label + " " + fmt(pct, "%.0f%%") : "")
         .append("</td>");
    }

    private static void trend(StringBuilder h, List<GlucoseMetrics> trend) {
        section(h, "Trend 4 tygodni");
        table(h, List.of("Tydzień", "TIR", "<70", ">180", "Średnia", "CV", "GMI", "Insulina/d", "Węgl./d"), trend,
              t -> List.of(t.from() + " – " + t.to(), fmt(t.inRangePct(), "%.0f%%"),
                           fmt(sum(t.lowPct(), t.veryLowPct()), "%.1f%%"),
                           fmt(sum(t.highPct(), t.veryHighPct()), "%.0f%%"), fmt(t.mean(), "%.0f"),
                           fmt(t.cv(), "%.0f%%"), fmt(t.gmi(), "%.1f%%"), fmt(t.insulinPerDay(), "%.1f"),
                           fmt(t.carbsPerDay(), "%.0f")));
    }

    private static void days(StringBuilder h, List<GlucoseMetricsCalculator.DayStats> days) {
        section(h, "Dni");
        table(h, List.of("Dzień", "TIR", "<70", ">180", "Średnia", "CV", "Min–max", "Węgl.", "Insulina", "Hipo"),
              days, d -> List.of(d.weekday() + " " + d.date()
                                                      .substring(5), fmt(d.inRangePct(), "%.0f%%"),
                                 fmt(d.belowPct(), "%.1f%%"), fmt(d.abovePct(), "%.0f%%"), fmt(d.mean(), "%.0f"),
                                 fmt(d.cv(), "%.0f%%"), d.min() == null ? "–" : d.min() + "–" + d.max(),
                                 fmt(d.carbs(), "%.0f g"), fmt(d.insulin(), "%.1f U"),
                                 String.valueOf(d.hypoEvents())));
    }

    private static void settings(StringBuilder h, ReportAnalysis a, AiAnalysis ai) {
        section(h, "Ustawienia: baza, IC, ISF");
        if (!a.profile()
              .isEmpty()) {
            h.append("<div style=\"color:" + GREY + ";\">Profil teraz: ")
             .append(esc(String.valueOf(a.profile()
                                         .get("profil"))))
             .append(" ")
             .append(a.profile()
                      .get("procent"))
             .append("%, baza ")
             .append(a.profile()
                      .get("bazaTeraz"))
             .append(" U/h, IC ")
             .append(a.profile()
                      .get("icTeraz"))
             .append(" g/U, ISF ")
             .append(a.profile()
                      .get("isfTeraz"))
             .append(" mg/dl/U. Zmiany profilu: ")
             .append(esc(a.profileSwitches()
                          .isEmpty() ? "brak" : String.join("; ", a.profileSwitches())))
             .append("</div>");
        }
        if (ai != null && !ai.settingsRecommendations()
                             .isEmpty()) {
            table(h, List.of("Obszar", "Kiedy", "Sugestia", "Dlaczego", "Pewność"), ai.settingsRecommendations(),
                  r -> List.of(r.area(), r.period(), r.suggestion(), r.rationale(), r.confidence()));
        }
        // The code's hourly settings signals go to the model only (summary "sygnalyUstawien", get_settings_signals):
        // the mail shows what the model made of them, not the raw table.
        if (a.loop()
             .samples() > 0) {
            h.append("<div style=\"color:" + GREY + ";\">Pętla (")
             .append(a.loop()
                      .days())
             .append(" dni): autosens mediana ")
             .append(fmt(a.loop()
                          .sensitivityRatio(), "%.2f"))
             .append(" (10-90%: ")
             .append(fmt(a.loop()
                          .ratioP10(), "%.2f"))
             .append("–")
             .append(fmt(a.loop()
                          .ratioP90(), "%.2f"))
             .append("), ISF pętli / ISF profilu ")
             .append(fmt(a.loop()
                          .isfToProfile(), "%.2f"))
             .append(a.loop()
                      .dynamicIsf() ? ", Dynamic ISF włączony od " + a.loop()
                                                                         .dynamicIsfSince() : "")
             .append(", IOB mediana ")
             .append(fmt(a.loop()
                          .insulin()
                          .iob(), "%.2f U"))
             .append(a.loop()
                      .insulin()
                      .pctClosedLoop() == null ? "" : ", pętla zamknięta " + fmt(a.loop()
                                                                                    .insulin()
                                                                                    .pctClosedLoop(), "%.1f%%")
                                                       + " czasu")
             .append(".</div>");
        }
        if (a.settings()
             .dawnRise() != null) {
            h.append("<div style=\"font-size:12px;color:" + GREY + ";\">Zjawisko brzasku: mediana zmiany 3:00→7:00 = ")
             .append(fmt(a.settings()
                          .dawnRise(), "%+.0f mg/dl"))
             .append(" (")
             .append(a.settings()
                      .dawnNights())
             .append(" nocy bez posiłków).</div>");
        }
    }

    /**
     * Only the model's synthesis (at most 3 findings). The per-food and per-meal tables go to the model
     * (get_food_impact, get_meals), not to the mail.
     */
    private static void meals(StringBuilder h, ReportAnalysis a, AiAnalysis ai) {
        section(h, "Posiłki i produkty");
        if (ai != null && !ai.mealFindings()
                             .isEmpty()) {
            table(h, List.of("Produkt / posiłek", "Problem", "Sugestia"), ai.mealFindings(),
                  f -> List.of(f.subject(), f.problem(), f.suggestion()));
        } else {
            h.append("<div style=\"font-size:12px;color:" + GREY + ";\">")
             .append(ai == null ? "Wnioski o posiłkach i produktach pisze model AI (tu niedostępny). "
                     : "Model nie znalazł w tym tygodniu wyraźnego problemu z posiłkami. ")
             .append("Posiłków w tygodniu: ")
             .append(a.weekMeals()
                      .size())
             .append(".</div>");
        }
    }

    private static void timing(StringBuilder h, ReportAnalysis a, AiAnalysis ai) {
        section(h, "Pora i sposób jedzenia");
        if (ai != null) {
            bullets(h, ai.timingFindings());
        }
        Function<MealImpactAnalyzer.GroupStats, List<String>> row = g -> List.of(esc(g.group()),
                                                                                 String.valueOf(g.meals()),
                                                                                 fmt(g.medianPeakRise(), "%+.0f"),
                                                                                 fmt(g.medianLateRise(), "%+.0f"),
                                                                                 fmt(g.medianCarbRatio(), "%.2f"),
                                                                                 fmt(g.hyperPct(), "%.0f%%"),
                                                                                 fmt(g.hypoPct(), "%.0f%%"));
        List<String> headers = List.of("Grupa (28 dni)", "Posiłki", "Wzrost 0–3 h", "Wzrost 3–6 h",
                                       "Efektywne / wpisane", "Hiper", "Hipo");
        List<Map.Entry<String, List<MealImpactAnalyzer.GroupStats>>> groups = List.of(
                Map.entry("Pora dnia", a.meals()
                                        .byWindow()),
                Map.entry("Bolus względem jedzenia", a.meals()
                                                      .byPrebolus()),
                Map.entry("Tłuszcz i białko (WBT)", a.meals()
                                                     .byFatProtein()),
                Map.entry("Podjadanie", a.meals()
                                         .snacks()));
        if (groups.stream()
                  .anyMatch(g -> !g.getValue()
                                   .isEmpty())) {
            groupedTable(h, headers, groups, row);
            note(h, "Wzrost = mediana wzrostu glikemii od startu posiłku (mg/dl). Efektywne / wpisane = ile "
                    + "węglowodanów wyjaśnia insulina i zmiana glikemii w stosunku do wpisanych (> 1,3: prawdopodobnie "
                    + "więcej, niż wpisano; < 0,7: mniej albo za dużo insuliny). Hiper / Hipo = % posiłków z glikemią "
                    + "> 250 / < 70 w ciągu 5 h.");
        }
        hypoTreatments(h, a.meals()
                           .hypoTreatments());
        wbtCalibration(h, a.wbtCalibration());
        bolusCalibration(h, a.bolusCalibration());
        snackSignals(h, a.snackSignals());
    }

    /** The watch's snack signals (approximate carbs) of 28 days; nothing when there were none. */
    static void snackSignals(StringBuilder h, SnackSignalAnalyzer.SnackSignals s) {
        if (s == null || s.count() == 0) {
            return;
        }
        subsection(h, "Sygnały przekąsek z zegarka");
        boolean change = s.suggestions()
                          .stream()
                          .anyMatch(x -> !x.equals("za mało danych"));
        verdict(h, change, change ? s.suggestions()
                                     .get(0) : "Bez zmian w gramach sygnałów", null);
        StringBuilder sizes = new StringBuilder();
        s.bySize()
         .forEach((g, n) -> sizes.append(sizes.isEmpty() ? "" : ", ")
                                 .append(n)
                                 .append(" × ")
                                 .append(g)
                                 .append(" g"));
        note(h, "%d sygnałów w 28 dni (%s); hipo < 70 w 4 h po %d (%s%%). Bloki z przewagą sygnałów: %d, mediana "
                        .formatted(s.count(), sizes, s.hypo4h(), s.hypoPct() == null ? "–" : fmt(s.hypoPct(), "%.0f"),
                                   s.dominatedBlocks())
                + "efektywne / wpisane: " + (s.medianRatio() == null ? "–" : fmt(s.medianRatio(), "%.2f"))
                + ". Gramy są stałe w aplikacji zegarka (5 / 10 / 15 / 20 g); zmiana wymaga jej przebudowania."
                + (s.suggestedEatenShare() == null ? "" : " Dawka po sygnale: propozycja snack-signal.eaten-share = "
                + fmt(s.suggestedEatenShare(), "%.1f") + " (część podanych gramów, dla której dawka ma być bezpieczna)."));
    }

    /** Food eaten during lows: counted apart from the meals. */
    static void hypoTreatments(StringBuilder h, List<MealImpactAnalyzer.HypoTreatment> treatments) {
        if (treatments.isEmpty()) {
            return;
        }
        h.append("<p><b>Leczenie hipo</b> (jedzenie przy glikemii &lt; 70, poza statystykami posiłków): ")
         .append(treatments.size())
         .append(", ostatnie:</p>\n");
        table(h, List.of("Kiedy", "Węglowodany", "Produkty", "Najniżej", "Po 1 h"),
              treatments.subList(Math.max(0, treatments.size() - 10), treatments.size()),
              t -> List.of(t.time(), fmt(t.carbs(), "%.0f g"), String.join(", ", t.foods()),
                           String.valueOf(t.lowestBg()), t.bgAfter1h() == null ? "–" : String.valueOf(t.bgAfter1h())));
    }

    /** The calculator's meal doses vs the meals' outcomes per meal window, and the code signals. */
    static void bolusCalibration(StringBuilder h, BolusCalibrationAnalyzer.BolusCalibration c) {
        if (c == null) {
            return;
        }
        subsection(h, "Dawka do posiłku z kalkulatora");
        List<BolusCalibrationAnalyzer.WindowStats> changes = c.windows()
                                                             .stream()
                                                             .filter(w -> w.suggested() != null)
                                                             .toList();
        if (changes.isEmpty()) {
            verdict(h, false, c.meals() == 0 ? "Brak posiłków z dawką z kalkulatora" : "Bez zmian w części dawki",
                    null);
        } else {
            // windows with the same change on one line: "mniejsza część dawki 90% → 85%: obiad, kolacja"
            Map<String, List<String>> byChange = new java.util.LinkedHashMap<>();
            changes.forEach(w -> byChange.computeIfAbsent((w.suggested() < w.fraction() ? "mniejsza" : "większa")
                                                                  + " część dawki " + pct(w.fraction()) + " → "
                                                                  + pct(w.suggested()), k -> new java.util.ArrayList<>())
                                         .add(w.window()));
            verdict(h, true, "Sugestia: " + byChange.entrySet()
                                                    .stream()
                                                    .map(e -> e.getKey() + ": " + String.join(", ", e.getValue()))
                                                    .collect(java.util.stream.Collectors.joining("; ")),
                    String.join(", ", c.suggestions()));
        }
        h.append("<div>")
         .append(c.doses())
         .append(" dawek z kalkulatora w 28 dniach, ")
         .append(c.meals())
         .append(" z nich przy posiłkach, które można ocenić.");
        if (!"nie dotyczy".equals(c.iobSignal())) {
            h.append(" Waga IOB: ")
             .append(esc(c.iobSignal()))
             .append(" (")
             .append(esc(c.iobReason()))
             .append(").");
        }
        h.append("</div>");
        if (c.meals() > 0) {
            rawTable(h, List.of("Pora", "Posiłki", "Hipo w 5 h", "Wzrost 0–3 h", "Efektywne / wpisane",
                                "Część dawki teraz", "Sugestia"), c.windows(),
                     w -> List.of(esc(w.window()), String.valueOf(w.meals()), fmt(w.hypoPct(), "%.0f%%"),
                                  fmt(w.medianPeakRise(), "%+.0f"), fmt(w.medianCarbRatio(), "%.2f"),
                                  pct(w.fraction()), w.suggested() == null ? grey(w.signal())
                                          : "<b>" + esc(w.signal()) + " do " + pct(w.suggested()) + "</b>"));
            note(h, "Część dawki = jaką część insuliny na węglowodany posiłku kalkulator podaje od razu; resztę "
                    + "dokłada pętla. Mniejsza część = mniej hipo po posiłku, ale wyższy wzrost. Efektywne / wpisane "
                    + "> 1 = węglowodanów było więcej, niż wpisano.");
        }
        BolusCalibrationAnalyzer.ActivityStats activity = c.activity();
        if (activity != null && activity.groups()
                                        .stream()
                                        .anyMatch(g -> g.meals() > 0)) {
            boolean enough = !"za mało danych".equals(activity.signal());
            h.append("<div style=\"margin-top:6px;\"><b>Ruch przed posiłkiem</b> (kroki z ostatniej godziny "
                             + "zmniejszają dawkę): ")
             .append(esc(activity.signal()))
             .append(activity.suggestions()
                             .isEmpty() ? "" : " → <b>" + esc(String.join(", ", activity.suggestions())) + "</b>")
             .append(" <span style=\"color:" + GREY + ";\">(")
             .append(esc(activity.reason()))
             .append(")</span></div>\n");
            if (enough) {
                table(h, List.of("Grupa", "Posiłki", "Hipo w 5 h", "Wzrost 0–3 h"), activity.groups(),
                      g -> List.of(g.group(), String.valueOf(g.meals()), fmt(g.hypoPct(), "%.0f%%"),
                                   fmt(g.medianPeakRise(), "%+.0f")));
            }
        }
        note(h, "Jak kalkulator liczy dawkę: " + c.rules() + ".");
    }

    /** Header line of a calibration block inside a section. */
    private static void subsection(StringBuilder h, String title) {
        h.append("<div style=\"font-size:15px;font-weight:bold;margin:16px 0 4px;\">")
         .append(esc(title))
         .append("</div>");
    }

    /** A highlighted verdict: blue for a suggested change, grey for none; {@code keys} = the application.yml change. */
    private static void verdict(StringBuilder h, boolean change, String headline, String keys) {
        h.append("<div style=\"padding:6px 10px;margin:4px 0;line-height:1.5;background:")
         .append(change ? "#e3f2fd" : "#f5f5f5")
         .append(";border-left:4px solid ")
         .append(change ? "#1565c0" : "#9e9e9e")
         .append(";\"><b>")
         .append(esc(headline))
         .append("</b>");
        if (keys != null && !keys.isBlank()) {
            h.append("<div style=\"font-size:12px;color:" + GREY + ";\">Ustawienie: ")
             .append(esc(keys))
             .append("</div>");
        }
        h.append("</div>");
    }

    /** Meals with WBT before and after the current extended carbs rules, and the code signal. */
    static void wbtCalibration(StringBuilder h, WbtCalibrationAnalyzer.WbtCalibration c) {
        if (c == null) {
            return;
        }
        subsection(h, "WBT do AAPS (eCarbs z tłuszczu i białka)");
        EcarbsModelFitter.Fit fit = c.fit();
        List<String[]> changes = parseChanges(c.suggestion());
        if (!changes.isEmpty()) {
            verdict(h, true, "Sugestia: " + changes.stream()
                                                   .map(ch -> ch[1] + (ch[2].isEmpty() ? ": " : " " + ch[2] + " → ")
                                                           + ch[3])
                                                   .collect(java.util.stream.Collectors.joining(", ")),
                    c.suggestion());
        } else {
            verdict(h, false, switch (c.signal()) {
                case "za mało danych" -> "Za mało danych, by ocenić reguły";
                case "bez zmian" -> "Bez zmian w regułach";
                default -> c.signal();
            }, c.suggestion());
        }
        String why = switch (c.signal()) {
            case "zmniejszyć factor" -> "Za dużo hipo po posiłkach z WBT, a w chwili hipo AAPS wciąż liczył dużo "
                    + "niewchłoniętych węglowodanów (COB). Znaczy to, że do AAPS idzie za dużo WBT jako eCarbs i pętla "
                    + "daje do nich insulinę, której nie trzeba.";
            case "zwiększyć factor" -> "Mało hipo, a glikemia wyraźnie rośnie 3–6 h po posiłkach z WBT: eCarbs są za "
                    + "małe na tłuszcz i białko.";
            case "dopasować model" -> "Dopasowanie reguł do posiłków z 28 dni (niżej) wskazuje inne wartości.";
            case "za mało danych" -> "Po zmianie reguł jest za mało posiłków z co najmniej 1 WBT.";
            default -> null;
        };
        h.append("<div>");
        if (why != null) {
            h.append(esc(why))
             .append(" ");
        }
        h.append("<span style=\"color:" + GREY + ";\">Liczby: ")
         .append(esc(c.reason()))
         .append(".</span></div>");
        wbtBeforeAfter(h, c);
        wbtFit(h, fit);
        note(h, "Reguły od " + c.since() + ": " + c.rules() + ". Wcześniej " + c.previousRules() + ".");
    }

    /** Before vs after the current rules, one row per WBT group, each cell "before → after" coloured by direction. */
    private static void wbtBeforeAfter(StringBuilder h, WbtCalibrationAnalyzer.WbtCalibration c) {
        Map<String, WbtCalibrationAnalyzer.PeriodStats[]> byGroup = new java.util.LinkedHashMap<>();
        for (WbtCalibrationAnalyzer.PeriodStats p : c.periods()) {
            String group = p.group()
                            .replace(" (bez eCarbs)", "");
            byGroup.computeIfAbsent(group, g -> new WbtCalibrationAnalyzer.PeriodStats[2])[
                    "przed zmianą".equals(p.period()) ? 0 : 1] = p;
        }
        if (byGroup.isEmpty()) {
            return;
        }
        h.append("<div style=\"margin-top:6px;\">Czy po zmianie z ")
         .append(esc(c.since()))
         .append(" jest lepiej? Posiłki z 28 dni przed zmianą → posiłki po zmianie:</div>");
        rawTable(h, List.of("Posiłki", "Liczba", "Hipo w 6 h", "COB przy hipo", "Wzrost 3–6 h", "Insulina pętli",
                            "Wynik"), List.copyOf(byGroup.entrySet()), e -> {
            WbtCalibrationAnalyzer.PeriodStats b = e.getValue()[0];
            WbtCalibrationAnalyzer.PeriodStats a = e.getValue()[1];
            return List.of(esc(e.getKey()) + (e.getKey()
                                                .startsWith("poniżej 1") ? grey(" (teraz bez eCarbs)") : ""),
                           (b == null ? 0 : b.meals()) + " → " + (a == null ? 0 : a.meals()),
                           change(b == null ? null : b.hypo6hPct(), a == null ? null : a.hypo6hPct(), "%.0f%%", 5,
                                  false),
                           change(b == null ? null : b.medianCobAtLow(), a == null ? null : a.medianCobAtLow(),
                                  "%.0f g", 10, false),
                           change(b == null ? null : b.medianLateRise(), a == null ? null : a.medianLateRise(),
                                  "%+.0f", 15, false),
                           change(b == null ? null : b.medianLoopExtra(), a == null ? null : a.medianLoopExtra(),
                                  "%.1f U", 0.5, null),
                           wbtOutcome(b, a));
        });
        note(h, "Hipo w 6 h = % posiłków z glikemią < 70 w ciągu 6 h. COB przy hipo = ile węglowodanów AAPS uważał "
                + "jeszcze za niewchłonięte, gdy cukier spadł < 70 (mediana; dużo = eCarbs za duże). Wzrost 3–6 h = "
                + "późny wzrost od tłuszczu i białka (dużo = eCarbs za małe). Insulina pętli = SMB i baza tymczasowa "
                + "ponad plan w 5 h. Zielone = lepiej, czerwone = gorzej.");
    }

    /** "lepiej" / "gorzej" / "bez wyraźnej zmiany" from the hypo share and the late rise; few meals: no verdict. */
    static String wbtOutcome(WbtCalibrationAnalyzer.PeriodStats before, WbtCalibrationAnalyzer.PeriodStats after) {
        if (before == null || after == null || before.meals() < 5 || after.meals() < 5) {
            return grey("za mało posiłków");
        }
        double hypo = delta(before.hypo6hPct(), after.hypo6hPct());
        double late = delta(before.medianLateRise(), after.medianLateRise());
        boolean hypoBetter = hypo <= -5;
        boolean hypoWorse = hypo >= 5;
        boolean lateWorse = late >= 15;
        boolean lateBetter = late <= -15;
        if (hypoBetter && lateWorse || hypoWorse && lateBetter) {
            return "↕ mieszany (" + (hypoBetter ? "mniej hipo, wyższy późny wzrost" : "więcej hipo, niższy późny wzrost")
                    + ")";
        }
        if (hypoBetter || lateBetter) {
            return "<span style=\"color:" + GREEN + ";\"><b>✓ lepiej</b></span>";
        }
        if (hypoWorse || lateWorse) {
            return "<span style=\"color:" + RED + ";\"><b>✗ gorzej</b></span>";
        }
        return grey("bez wyraźnej zmiany");
    }

    private static double delta(Double before, Double after) {
        return before == null || after == null ? 0 : after - before;
    }

    /**
     * "before → after", the after value green when better, red when worse by at least {@code threshold}.
     *
     * @param higherIsBetter null: neutral (grey)
     */
    static String change(Double before, Double after, String format, double threshold, Boolean higherIsBetter) {
        if (before == null && after == null) {
            return "–";
        }
        String text = esc(fmt(before, format)) + " → ";
        if (before == null || after == null || higherIsBetter == null || Math.abs(after - before) < threshold) {
            return text + esc(fmt(after, format));
        }
        boolean better = (after > before) == higherIsBetter;
        return text + "<b style=\"color:" + (better ? GREEN : RED) + ";\">" + esc(fmt(after, format)) + "</b>";
    }

    /** The fit of the eCarbs rules: hidden (one line) below its minimum of meal blocks, where it is only noise. */
    private static void wbtFit(StringBuilder h, EcarbsModelFitter.Fit fit) {
        if (fit == null) {
            return;
        }
        if (fit.meals() < fit.minMeals()) {
            note(h, "Dopasowanie reguł do posiłków z 28 dni: " + fit.meals() + " z " + fit.minMeals()
                    + " potrzebnych bloków posiłków z WBT, za mało, więc wyniku nie pokazuję."
                    + (fit.hypoOverride() ? " Sugestia wyżej wynika z hipo przy wysokim COB, nie z dopasowania." : ""));
            return;
        }
        h.append("<div style=\"margin-top:6px;\">Dopasowanie reguł do posiłków z 28 dni (")
         .append(fit.meals())
         .append(" bloków posiłków z WBT, pewność ")
         .append(esc(fit.confidence()))
         .append("):</div>");
        rawTable(h, List.of("Ustawienie", "Teraz", "Wychodzi z posiłków", "Na ten tydzień"), fit.params(),
                 p -> List.of(esc(wbtLabel(p.key())) + grey(" (" + p.key() + ")"), pct(p.current()),
                              p.fitted() == null ? "–" : pct(p.fitted()),
                              p.suggested() == null ? grey("bez zmian")
                                      : "<b>" + esc(p.direction()) + " do " + pct(p.suggested()) + "</b>"));
        note(h, "Propozycja to krok w stronę wyniku, ograniczony na tydzień."
                + (fit.hypoOverride() ? " Po hipo przy wysokim COB proponuję tylko zmniejszenia, nawet gdy wynik "
                + "dopasowania jest wyższy niż obecna wartość." : ""));
        List<EcarbsModelFitter.Band> bands = fit.bands()
                                                .stream()
                                                .filter(b -> b.meals() >= 3)
                                                .toList();
        if (!bands.isEmpty()) {
            h.append("<div style=\"margin-top:6px;\">Czy reguły pasują do różnych posiłków? Jaka część WBT była "
                             + "potrzebna jako eCarbs, a ile dają obecne reguły (mediany):</div>");
            rawTable(h, List.of("Posiłki", "Bloków", "Było potrzebne", "Reguły dają", "Ocena"), bands,
                     b -> List.of(esc(b.group()), String.valueOf(b.meals()),
                                  b.medianObserved() == null ? "–" : pct(b.medianObserved()),
                                  b.medianModel() == null ? "–" : pct(b.medianModel()), bandVerdict(b)));
            note(h, "Było potrzebne = ile węglowodanów ponad zjedzone wyjaśnia insulinę i zmianę glikemii, jako część "
                    + "WBT (45% = do AAPS powinno pójść 45% WBT). Blok = posiłki w odstępach krótszych niż 4 h. Grupy "
                    + "z mniej niż 3 blokami pominięte.");
        }
    }

    static String bandVerdict(EcarbsModelFitter.Band b) {
        if (b.medianObserved() == null || b.medianModel() == null) {
            return "–";
        }
        double d = b.medianObserved() - b.medianModel();
        if (Math.abs(d) < 0.1) {
            return "<span style=\"color:" + GREEN + ";\">pasują</span>";
        }
        return "<b>reguły dają za " + (d > 0 ? "mało" : "dużo") + "</b>";
    }

    private static String wbtLabel(String key) {
        return switch (key) {
            case "wbt-ecarbs.factor" -> "część WBT do AAPS (posiłek 2 WBT z węglowodanami)";
            case "wbt-ecarbs.per-wbt" -> "dodatek na każde WBT ponad 2";
            case "wbt-ecarbs.low-carb" -> "dodatek dla posiłku bez węglowodanów";
            case "wbt-ecarbs.max-factor" -> "górny limit części WBT";
            case "wbt-ecarbs.min-factor" -> "dolny limit części WBT";
            default -> key;
        };
    }

    /**
     * "wbt-ecarbs.factor: 0.4 → 0.3, wbt-ecarbs.max-factor: 0.6 → 0.5" (or "key: value") as {key, label, from, to}
     * with the values in percent; empty for null or an unparsable text.
     */
    static List<String[]> parseChanges(String suggestion) {
        if (suggestion == null || suggestion.isBlank()) {
            return List.of();
        }
        List<String[]> result = new java.util.ArrayList<>();
        for (String part : suggestion.split(",\\s*")) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("([\\w.-]+):\\s*(-?[\\d.]+)(?:\\s*→\\s*(-?[\\d.]+))?")
                                                               .matcher(part.trim());
            if (!m.matches()) {
                return List.of();
            }
            String key = m.group(1);
            String from = m.group(3) == null ? "" : pct(Double.parseDouble(m.group(2)));
            String to = pct(Double.parseDouble(m.group(3) == null ? m.group(2) : m.group(3)));
            result.add(new String[]{key, wbtLabel(key), from, to});
        }
        return result;
    }

    private static void factors(StringBuilder h, ReportAnalysis a, AiAnalysis ai) {
        section(h, "Inne czynniki");
        if (ai != null) {
            bullets(h, ai.factorFindings());
        }
        List<FactorAnalyzer.FactorEffect> sig = a.factors()
                                                 .significant()
                                                 .stream()
                                                 .limit(12)
                                                 .toList();
        if (sig.isEmpty()) {
            h.append("<div style=\"font-size:12px;color:" + GREY + ";\">Brak istotnych zależności (")
             .append(a.factors()
                      .days())
             .append(" dni danych; potrzeba co najmniej 5 dni w każdej grupie).</div>");
        } else {
            table(h, List.of("Czynnik", "Wartość", "Wynik", "Dni", "Średnio", "Pozostałe dni", "Różnica (95% CI)"), sig,
                  e -> List.of(e.factor(), e.value(), e.outcome(), e.days() + " / " + e.otherDays(),
                               fmt(e.meanWith(), "%.1f"), fmt(e.meanOther(), "%.1f"),
                               fmt(e.difference(), "%+.1f") + " (" + fmt(e.ciLow(), "%.1f") + "…"
                                       + fmt(e.ciHigh(), "%.1f") + ")"));
        }
    }

    private static void watch(StringBuilder h, ReportAnalysis a) {
        section(h, "Zegarek (Health Connect)");
        var w = a.wearable();
        if (!w.hasData()) {
            h.append("<div style=\"font-size:12px;color:" + GREY + ";\">Brak danych: włącz „Dane z zegarka” w aplikacji "
                             + "na telefonie (Samsung Health → Health Connect).</div>");
            return;
        }
        List<WearableAnalyzer.Period> periods = List.of(w.week(), w.previousWeek(), w.last28());
        List<String> headers = List.of("", "Ten tydzień", "Poprzedni", "28 dni");
        List<List<String>> rows = List.of(
                row("Dni z danymi", periods, p -> String.valueOf(p.days())),
                row("Kroki / dzień", periods, p -> str(p.steps())),
                row("Ćwiczenia min / dzień", periods, p -> str(p.exerciseMinutes())),
                row("Sen h / noc", periods, p -> fmt(p.sleepHours(), "%.1f")),
                row("Zaśnięcie (± min) / pobudka", periods, p -> p.bedtime() == null ? "–"
                        : p.bedtime() + (p.bedtimeSdMin() == null ? "" : " (±" + p.bedtimeSdMin() + ")") + " / "
                                + (p.wakeTime() == null ? "–" : p.wakeTime())),
                row("Wynik snu / energii (Samsung)", periods, p -> str(p.sleepScore()) + " / " + str(p.energyScore())),
                row("Czas aktywności min / kcal aktywne / piętra", periods, p -> str(p.activeMinutes()) + " / "
                        + str(p.activeCalories()) + " / " + str(p.floors())),
                row("Sen głęboki / REM min", periods, p -> str(p.deepSleepMinutes()) + " / "
                        + str(p.remSleepMinutes())),
                row("SpO2 w nocy % (min)", periods, p -> p.spo2Avg() == null ? "–"
                        : fmt(p.spo2Avg(), "%.1f") + " (" + fmt(p.spo2Min(), "%.0f") + ")"),
                row("Dystans km / dzień", periods, p -> fmt(p.distanceKm(), "%.1f")),
                row("Tętno spoczynkowe", periods, p -> str(p.restingHeartRate())),
                row("Ciśnienie (dni)", periods, p -> p.bpSystolic() == null ? "–"
                        : p.bpSystolic() + "/" + str(p.bpDiastolic()) + " (" + p.bpDays() + ")"),
                row("Waga kg (ostatnia)", periods, p -> fmt(p.weightKg(), "%.1f")),
                row("Tkanka tłuszczowa %", periods, p -> fmt(p.bodyFatPct(), "%.1f")));
        table(h, headers, rows, r -> r);
    }

    private static List<String> row(String label, List<WearableAnalyzer.Period> periods,
                                    Function<WearableAnalyzer.Period, String> cell) {
        List<String> r = new java.util.ArrayList<>();
        r.add(label);
        periods.forEach(p -> r.add(p == null ? "–" : cell.apply(p)));
        return r;
    }

    private static void risk(StringBuilder h, ReportAnalysis a, AiAnalysis ai) {
        section(h, "Ryzyko powikłań");
        RiskAssessmentCalculator.RiskAssessment r = a.risk();
        if (ai != null && !ai.riskAssessment()
                             .isEmpty()) {
            table(h, List.of("Obszar", "Poziom", "Uzasadnienie", "Zalecane badania"), ai.riskAssessment(),
                  x -> List.of(x.area(), x.level(), x.rationale(), x.recommendedChecks()));
        } else {
            table(h, List.of("Obszar", "Poziom", "Na podstawie"), r.risks(),
                  x -> List.of(x.area(), x.level(), String.join(", ", x.reasons())));
        }
        if (!r.consensusTargetsMissed()
              .isEmpty()) {
            h.append("<div>Cele konsensusu CGM niespełnione (14 dni): ")
             .append(esc(String.join("; ", r.consensusTargetsMissed())))
             .append("</div>");
        }
        if (!r.overdueChecks()
              .isEmpty()) {
            h.append("<div style=\"color:" + RED + ";\">Zaległe badania: ")
             .append(esc(String.join("; ", r.overdueChecks())))
             .append("</div>");
        }
        if (!r.missingChecks()
              .isEmpty()) {
            h.append("<div style=\"color:" + GREY + ";font-size:12px;\">Brak wpisanych wyników: ")
             .append(esc(String.join(", ", r.missingChecks())))
             .append(" (wpis: POST /health-record).</div>");
        }
        if (r.labVisit() != null) {
            h.append("<div>Następna wizyta w laboratorium: ")
             .append(esc(LabVisitPlanner.describe(r.labVisit())))
             .append("</div>");
        }
    }

    private static void gaps(StringBuilder h, ReportAnalysis a, AiAnalysis ai) {
        section(h, "Braki w danych");
        if (ai != null && !ai.dataGaps()
                             .isEmpty()) {
            table(h, List.of("Czego brakuje", "Dlaczego ważne", "Jak uzupełnić"), ai.dataGaps(),
                  g -> List.of(g.gap(), g.why(), g.how()));
        }
        var c = a.completeness();
        h.append("<div style=\"font-size:12px;color:" + GREY + ";\">Posiłki w tygodniu: ")
         .append(c.weekMeals())
         .append(" (bez składu: ")
         .append(c.weekMealsWithoutComposition())
         .append("); wzrosty bez zalogowanych węglowodanów: ")
         .append(c.unexplainedRises()
                  .size())
         .append("; dni bez posiłków: ")
         .append(c.daysWithoutMeals()
                  .size())
         .append("; dni z pokryciem CGM < 70%: ")
         .append(c.lowCoverageDays()
                  .size());
        h.append("; dni z danymi z zegarka: ")
         .append(c.weekWatchDays())
         .append("/7");
        if (c.loopStatusError() != null) {
            h.append("; stan pętli (devicestatus) niedostępny");
        }
        if (c.localizatorError() != null) {
            h.append("; lokalizator wkłuć niedostępny");
        } else if (c.siteChangesNotInLocalizator() > 0) {
            h.append("; wymiany wkłucia bez wpisu w lokalizatorze: ")
             .append(c.siteChangesNotInLocalizator());
        }
        h.append(".</div>");
    }

    static void section(StringBuilder h, String title) {
        h.append("<h3 style=\"margin:22px 0 6px;border-bottom:1px solid #ddd;padding-bottom:4px;\">")
         .append(esc(title))
         .append("</h3>");
    }

    static void list(StringBuilder h, String title, List<String> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        section(h, title);
        bullets(h, items);
    }

    static void bullets(StringBuilder h, List<String> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        h.append("<ul style=\"margin:4px 0;padding-left:20px;line-height:1.5;\">");
        items.forEach(i -> h.append("<li>")
                            .append(esc(i))
                            .append("</li>"));
        h.append("</ul>");
    }

    /** Like {@link #table}, but the cells are HTML (already escaped). */
    static <T> void rawTable(StringBuilder h, List<String> headers, List<T> rows, Function<T, List<String>> cells) {
        tableHead(h, headers);
        for (T row : rows) {
            rawRow(h, cells.apply(row));
        }
        h.append("</table>");
    }

    /** One table with a label row before each non-empty group; the cells are HTML (already escaped). */
    static <T> void groupedTable(StringBuilder h, List<String> headers, List<Map.Entry<String, List<T>>> groups,
                                 Function<T, List<String>> cells) {
        tableHead(h, headers);
        for (Map.Entry<String, List<T>> g : groups) {
            if (g.getValue()
                 .isEmpty()) {
                continue;
            }
            h.append("<tr><td colspan=\"")
             .append(headers.size())
             .append("\" style=\"padding:6px 8px 2px;font-weight:bold;color:#424242;border-bottom:1px solid #ddd;\">")
             .append(esc(g.getKey()))
             .append("</td></tr>");
            g.getValue()
             .forEach(row -> rawRow(h, cells.apply(row)));
        }
        h.append("</table>");
    }

    private static void tableHead(StringBuilder h, List<String> headers) {
        h.append("<table style=\"border-collapse:collapse;width:100%;font-size:13px;margin:4px 0;\"><tr>");
        headers.forEach(c -> h.append("<th style=\"" + TH + "\">")
                              .append(esc(c))
                              .append("</th>"));
        h.append("</tr>");
    }

    private static void rawRow(StringBuilder h, List<String> cells) {
        h.append("<tr>");
        cells.forEach(c -> h.append("<td style=\"" + TD + "\">")
                            .append(c)
                            .append("</td>"));
        h.append("</tr>");
    }

    /** Small grey explanation under a table. */
    static void note(StringBuilder h, String text) {
        h.append("<div style=\"font-size:11px;color:" + GREY + ";margin:2px 0 6px;\">")
         .append(esc(text))
         .append("</div>");
    }

    /** Escaped grey inline text. */
    static String grey(String text) {
        return "<span style=\"color:" + GREY + ";\">" + esc(text) + "</span>";
    }

    /** A fraction as percent: 0.475 → "48%". */
    static String pct(double fraction) {
        return Math.round(fraction * 100) + "%";
    }

    static <T> void table(StringBuilder h, List<String> headers, List<T> rows,
                                  Function<T, List<String>> cells) {
        h.append("<table style=\"border-collapse:collapse;width:100%;font-size:13px;margin:4px 0;\"><tr>");
        headers.forEach(c -> h.append("<th style=\"" + TH + "\">")
                              .append(esc(c))
                              .append("</th>"));
        h.append("</tr>");
        for (T row : rows) {
            h.append("<tr>");
            cells.apply(row)
                 .forEach(c -> h.append("<td style=\"" + TD + "\">")
                                .append(esc(c))
                                .append("</td>"));
            h.append("</tr>");
        }
        h.append("</table>");
    }

    static String fmt(Double value, String format) {
        return value == null ? "–" : String.format(Locale.forLanguageTag("pl"), format, value);
    }

    static String str(Integer value) {
        return value == null ? "–" : String.valueOf(value);
    }

    private static Double sum(Double a, Double b) {
        return a == null && b == null ? null : (a == null ? 0 : a) + (b == null ? 0 : b);
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
