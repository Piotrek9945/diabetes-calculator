package pl.diabetes.calculator.report;

import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.report.health.FoodPatternAnalyzer;
import pl.diabetes.calculator.report.health.HealthAnalysis;
import pl.diabetes.calculator.report.health.HealthSummary;
import pl.diabetes.calculator.report.health.NutritionSummary;
import pl.diabetes.calculator.report.health.SupplementSafety;
import pl.diabetes.calculator.report.health.SupplementValidator;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static pl.diabetes.calculator.report.ReportHtmlRenderer.GREY;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.RED;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.TD;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.TH;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.bullets;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.esc;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.section;
import static pl.diabetes.calculator.report.ReportHtmlRenderer.table;

/**
 * "Odżywianie i suplementacja" of the monthly mail: the diet pattern and the user's supplements (from code, shown
 * without AI too), then the agent's gaps, food advice, tests and supplement items. Doses blocked by
 * {@link SupplementValidator} are replaced with a warning.
 */
final class NutritionRenderer {

    static final String DISCLAIMER = "Zalecenia dotyczące suplementów są edukacyjne i nie są poradą lekarską. Przed "
            + "rozpoczęciem – zwłaszcza przy lekach na ciśnienie, chorobach wątroby lub nerek – skonsultuj je z "
            + "lekarzem lub farmaceutą. Nieprawidłowe wyniki badań omów z lekarzem.";
    static final String BLOCKED = "dawka wstrzymana – skonsultuj z lekarzem";

    private NutritionRenderer() {
    }

    /** @param nutritionError why the AI's nutrition part is missing while the rest of the analysis is there */
    static void render(StringBuilder h, HealthSummary s, HealthAnalysis ai, String nutritionError) {
        NutritionSummary n = s.nutrition();
        if (n == null) {
            return;
        }
        section(h, "Odżywianie i suplementacja");
        HealthAnalysis.Nutrition an = ai == null ? null : ai.nutrition();
        if (ai != null && an == null && nutritionError != null) {
            h.append("<p style=\"background:#fff3e0;padding:8px;border-left:4px solid #ef6c00;\">")
             .append("Porady AI o odżywianiu i suplementach niedostępne: ")
             .append(esc(nutritionError))
             .append(". Poniżej same liczby.</p>");
        }
        if (an != null && an.overview() != null && !an.overview()
                                                      .isBlank()) {
            h.append("<p style=\"line-height:1.5;\">")
             .append(esc(an.overview()))
             .append("</p>");
        }
        foodPatterns(h, n.foodPatterns());
        if (an != null) {
            dietGaps(h, an);
            mealPlan(h, an.mealPlan());
            foodFirst(h, an);
        }
        current(h, n);
        if (an != null) {
            supplementation(h, an, n, LocalDate.parse(s.to()));
            tests(h, an);
            if (an.tips() != null && !an.tips()
                                        .isEmpty()) {
                sub(h, "Wskazówki");
                bullets(h, an.tips());
            }
        }
    }

    private static void foodPatterns(StringBuilder h, FoodPatternAnalyzer.FoodPatterns p) {
        sub(h, "Jak często jesz grupy produktów (z logów posiłków)");
        if (p.meals() == 0) {
            note(h, "Brak zapisanych posiłków w historii.");
            return;
        }
        table(h, List.of("Grupa", "Dni/tydzień", "Udział kcal", "Przykłady"), p.groups(),
              g -> List.of(g.label(), String.valueOf(g.daysPerWeek()).replace('.', ','),
                           g.kcalSharePct() == null ? "–" : g.kcalSharePct() + "%", String.join(", ", g.examples())));
        if (!p.absentGroups()
              .isEmpty()) {
            note(h, "Nieobecne w logach: " + String.join(", ", p.absentGroups()) + ".");
        }
        note(h, "Pewność: %s – %s%% posiłków z nazwami produktów, %s%% produktów przypisanych do grup, %d dni z "
                .formatted(p.confidence(), str(p.coveragePct()), str(p.classifiedPct()), p.daysWithMeals())
                + "posiłkami (%s – %s). Brak grupy w logach nie znaczy, że jej nie jesz.".formatted(p.from(), p.to()));
    }

    private static void dietGaps(StringBuilder h, HealthAnalysis.Nutrition an) {
        if (an.dietGaps() == null || an.dietGaps()
                                        .isEmpty()) {
            return;
        }
        sub(h, "Możliwe luki w diecie");
        table(h, List.of("Luka", "Czego może brakować", "Skąd ten wniosek", "Pewność"), an.dietGaps(),
              g -> List.of(nz(g.gap()), nz(g.nutrients()), nz(g.evidence()), nz(g.confidence())));
    }

    /** Sample 3-day menu: one table per day (meal, dish, ingredients, numbered steps, time, carbs). */
    static void mealPlan(StringBuilder h, HealthAnalysis.MealPlan plan) {
        if (plan == null || plan.days() == null || plan.days()
                                                       .isEmpty()) {
            return;
        }
        sub(h, "Przykładowy jadłospis na 3 dni");
        if (plan.intro() != null && !plan.intro()
                                         .isBlank()) {
            note(h, plan.intro());
        }
        for (HealthAnalysis.PlanDay day : plan.days()) {
            if (day.meals() == null || day.meals()
                                          .isEmpty()) {
                continue;
            }
            h.append("<p style=\"margin:10px 0 4px\"><b>")
             .append(esc(nz(day.day())))
             .append("</b></p>");
            h.append("<table style=\"border-collapse:collapse;width:100%;font-size:13px\"><tr>");
            for (String head : List.of("Posiłek", "Potrawa i składniki", "Przygotowanie", "Czas", "Węgl. ~")) {
                h.append("<th style=\"text-align:left;border-bottom:1px solid #ccc;padding:4px\">")
                 .append(head)
                 .append("</th>");
            }
            h.append("</tr>");
            for (HealthAnalysis.PlanMeal m : day.meals()) {
                String cell = "<td style=\"vertical-align:top;border-bottom:1px solid #eee;padding:4px\">";
                h.append("<tr>")
                 .append(cell)
                 .append(esc(nz(m.meal())))
                 .append("</td>")
                 .append(cell)
                 .append("<b>")
                 .append(esc(nz(m.dish())))
                 .append("</b><br>")
                 .append(esc(String.join(", ", m.ingredients() == null ? List.of() : m.ingredients())));
                if (m.why() != null && !m.why()
                                         .isBlank()) {
                    h.append("<br><i>")
                     .append(esc(m.why()))
                     .append("</i>");
                }
                h.append("</td>")
                 .append(cell)
                 .append("<ol style=\"margin:0;padding-left:18px\">");
                for (String step : m.steps() == null ? List.<String>of() : m.steps()) {
                    h.append("<li>")
                     .append(esc(step))
                     .append("</li>");
                }
                h.append("</ol></td>")
                 .append(cell)
                 .append(m.minutes() > 0 ? m.minutes() + " min" : "–")
                 .append("</td>")
                 .append(cell)
                 .append(m.carbsG() > 0 ? m.carbsG() + " g" : "–")
                 .append("</td></tr>");
            }
            h.append("</table>");
        }
        note(h, "Węglowodany to szacunek AI na porcję – przed bolusem sprawdź w kalkulatorze lub na etykietach.");
    }

    private static void foodFirst(StringBuilder h, HealthAnalysis.Nutrition an) {
        if (an.foodFirst() == null || an.foodFirst()
                                         .isEmpty()) {
            return;
        }
        sub(h, "Najpierw jedzenie");
        bullets(h, an.foodFirst()
                     .stream()
                     .map(f -> "%s – %s. Ile: %s. %s".formatted(nz(f.advice()), nz(f.whyImportant()), nz(f.howMuch()),
                                                                 nz(f.coversGap())))
                     .toList());
    }

    private static void current(StringBuilder h, NutritionSummary n) {
        List<NutritionSummary.SupplementView> active = n.supplements()
                                                        .stream()
                                                        .filter(NutritionSummary.SupplementView::active)
                                                        .toList();
        sub(h, "Co bierzesz teraz");
        if (active.isEmpty()) {
            note(h, "Brak wpisów w kafelku „Suplementy i leki 💊”.");
        } else {
            table(h, List.of("Nazwa", "Dawka", "Jak", "Od"), active,
                  v -> List.of(v.name() + ("MEDICATION".equals(v.kind()) ? " (lek)" : ""),
                               v.dose() == null ? "–" : SupplementSafety.fmt(v.dose()) + " " + nz(v.unit()),
                               nz(v.routine()), v.since() + " (" + v.monthsTaken() + " mies.)"));
        }
    }

    private static void supplementation(StringBuilder h, HealthAnalysis.Nutrition an, NutritionSummary n,
                                        LocalDate today) {
        if (an.supplementation() == null || an.supplementation()
                                               .isEmpty()) {
            return;
        }
        List<SupplementValidator.Warning> warnings = SupplementValidator.validate(an, n, today);
        sub(h, "Suplementy – zalecenia");
        for (HealthAnalysis.SupplementAdvice a : an.supplementation()) {
            List<SupplementValidator.Warning> mine = warnings.stream()
                                                             .filter(w -> w.item()
                                                                           .equals(a.name()))
                                                             .toList();
            boolean blocked = mine.stream()
                                  .anyMatch(SupplementValidator.Warning::blockDose);
            h.append("<div style=\"margin:10px 0 2px;font-weight:bold;\">")
             .append(esc(a.name() + " – " + nz(a.status())))
             .append("<span style=\"font-weight:normal;color:" + GREY + ";\"> · dowody ")
             .append(esc(nz(a.evidenceGrade())))
             .append(" · pewność ")
             .append(esc(nz(a.confidence())))
             .append("</span></div>");
            for (SupplementValidator.Warning w : mine) {
                h.append("<div style=\"border-left:4px solid " + RED + ";background:#ffebee;padding:4px 8px;"
                                 + "margin:2px 0;\">⚠️ ")
                 .append(esc(w.message()))
                 .append("</div>");
            }
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[]{"Forma i produkt", join(a.form(), a.productExamples())});
            rows.add(new String[]{"Dawka i sposób", blocked ? BLOCKED : join(dose(a), a.routine())});
            rows.add(new String[]{"Jak długo", nz(a.duration())});
            rows.add(new String[]{"Dlaczego ważne", nz(a.whyImportant())});
            rows.add(new String[]{"Skąd ten wniosek", nz(a.evidence())});
            if (a.effectAssessment() != null && !a.effectAssessment()
                                                  .isBlank()) {
                rows.add(new String[]{"Efekt dotychczas", a.effectAssessment()});
            }
            rows.add(new String[]{"Dlaczego ta forma", nz(a.whyThisProduct())});
            rows.add(new String[]{"Dlaczego ta dawka", blocked ? BLOCKED : nz(a.whyThisDosing())});
            rows.add(new String[]{"Badanie kontrolne", join(labLabel(a.labToConfirm()), a.retest())});
            h.append("<table style=\"border-collapse:collapse;width:100%;font-size:13px;margin:2px 0 8px;\">");
            for (String[] r : rows) {
                h.append("<tr><th style=\"" + TH + "width:170px;\">")
                 .append(esc(r[0]))
                 .append("</th><td style=\"" + TD + "\">")
                 .append(esc(r[1]))
                 .append("</td></tr>");
            }
            h.append("</table>");
        }
        note(h, "Zaczynasz, nie bierzesz albo odkładasz? Zaznacz to w kafelku „Suplementy i leki 💊” (Zaczynam / "
                + "Nie biorę / Później) – następny przegląd sprawdzi efekt.");
        h.append("<p style=\"font-size:12px;background:#fff3e0;padding:6px 8px;border-left:4px solid #ef6c00;\">")
         .append(esc(DISCLAIMER))
         .append("</p>");
    }

    private static void tests(StringBuilder h, HealthAnalysis.Nutrition an) {
        List<String> items = new ArrayList<>();
        if (an.testsToDo() != null) {
            an.testsToDo()
              .forEach(t -> items.add("%s – %s (%s)".formatted(labLabel(t.type()), nz(t.reason()), nz(t.when()))));
        }
        if (an.otherTests() != null) {
            an.otherTests()
              .forEach(t -> items.add("%s – %s (wpisz jako „Inne badanie”)".formatted(nz(t.name()), nz(t.reason()))));
        }
        if (!items.isEmpty()) {
            sub(h, "Badania do sprawdzenia diety i suplementów");
            bullets(h, items);
        }
    }

    static String dose(HealthAnalysis.SupplementAdvice a) {
        if (a.dailyAmount() <= 0) {
            return "";
        }
        return SupplementSafety.fmt(a.dailyAmount()) + " " + nz(a.amountUnit()) + " dziennie";
    }

    static String labLabel(String type) {
        if (type == null || type.isBlank()) {
            return "";
        }
        if (HealthRecordType.BP.equals(type)) {
            return "ciśnienie tętnicze";
        }
        try {
            return HealthRecordType.valueOf(type)
                                   .getLabel();
        } catch (RuntimeException e) {
            return type;
        }
    }

    private static void sub(StringBuilder h, String title) {
        h.append("<h4 style=\"margin:14px 0 4px;\">")
         .append(esc(title))
         .append("</h4>");
    }

    private static void note(StringBuilder h, String text) {
        h.append("<p style=\"font-size:12px;color:" + GREY + ";margin:4px 0;\">")
         .append(esc(text))
         .append("</p>");
    }

    private static String join(String a, String b) {
        String x = nz(a);
        String y = nz(b);
        if (x.isEmpty()) {
            return y;
        }
        return y.isEmpty() ? x : x + "; " + y;
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }

    private static String str(Integer v) {
        return v == null ? "–" : String.valueOf(v);
    }
}
