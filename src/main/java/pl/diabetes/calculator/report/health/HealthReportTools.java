package pl.diabetes.calculator.report.health;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WellbeingCheckin;
import pl.diabetes.calculator.report.agent.AgentLoop;
import pl.diabetes.calculator.report.agent.ReportTools.ToolSpec;
import pl.diabetes.calculator.report.metrics.FactorAnalyzer;

import java.time.LocalDate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tools of the monthly health agent: details from the same {@link HealthData}. */
public class HealthReportTools implements AgentLoop.Tools {

    private static final Map<String, Object> DAYS = Map.of("type", "integer", "description",
                                                           "ile dni wstecz od końca okresu (7-180); glikemia jest "
                                                                   + "z ostatnich 90 dni, autosens z okresu raportu");
    private static final Map<String, Object> METRIC = Map.of("type", "string", "enum",
                                                             List.copyOf(DailyHealthTable.METRICS.keySet()));

    public static final List<ToolSpec> SPECS = List.of(
            new ToolSpec("get_daily_data", "Tabela dzień po dniu łącząca wszystkie źródła: sen (długość, pora, "
                    + "fazy, SpO2), kroki, ćwiczenia, tętno spoczynkowe, ciśnienie, masa, glikemia dnia (TIR, "
                    + "średnia, CV, hipo), noc po tym dniu, insulina, węglowodany, kcal i białko, pora ostatniego "
                    + "posiłku, autosens. Opis pól: " + DailyHealthTable.METRICS, Map.of("days", DAYS)),
            new ToolSpec("compare_days", "Porównanie policzone przez kod: dni, w których metric op threshold, "
                    + "vs pozostałe dni, na mierze outcome tego samego (lag_days 0) lub następnego dnia (1). "
                    + "Zwraca liczbę dni w grupach, średnie, różnicę z 95% przedziałem bootstrap i czy istotne; "
                    + "przy mniej niż 5 dniach w grupie tylko liczby dni. Używaj do powiązań między obszarami.",
                         Map.of("metric", METRIC, "op", Map.of("type", "string", "enum",
                                                                 List.of(">=", "<=", ">", "<")),
                                "threshold", Map.of("type", "number"), "outcome", METRIC,
                                "lag_days", Map.of("type", "integer", "enum", List.of(0, 1)), "days", DAYS)),
            new ToolSpec("get_activity_by_hour", "Kroki i tętno z zegarka wg godziny doby (średnio na dzień) i "
                    + "wg dnia tygodnia (kroki dziennie, tętno, podział na noc/rano/popołudnie/wieczór, "
                    + "najaktywniejsze godziny, najwyższe tętno), tabela dzień po dniu (24 wartości tętna, kroków i minut aktywności), np. poniedziałki vs "
                    + "piątki, pora ruchu a sen i ciśnienie. Kroki godzinowe bywają niedostępne (suma dzienna "
                    + "rozłożona równo) – wtedy porę ruchu oceniaj z tętna. "
                    + "Domyślnie okres raportu.", Map.of("days", DAYS)),
            new ToolSpec("get_factor_effects", "Czynniki dnia (zegarek, posiłki, aktywność, notatki: alkohol, "
                    + "choroba, stres, wkłucie, sensor; gorszy dzień z tygodniowej ankiety samopoczucia) i ich wpływ na glikemię (TIR, średnia, CV, noc, na czczo) "
                    + "z raportu tygodniowego, policzone na dłuższym okresie: liczby dni, różnica, 95% przedział, "
                    + "istotne. scope: okres = okres raportu, historia = ostatnie 90 dni.",
                         Map.of("scope", Map.of("type", "string", "enum", List.of("okres", "historia")))),
            new ToolSpec("get_weekly_reports", "Pełna analiza AI raportów tygodniowych z ostatnich 12 tygodni "
                    + "(wskazówki, obserwacje, pytania i odpowiedzi użytkownika), od najstarszego.", Map.of()),
            new ToolSpec("get_health_records", "Wszystkie wpisane wyniki badań (data, typ, wartość, uwagi).",
                         Map.of()),
            new ToolSpec("get_previous_monthly", "Poprzednie raporty miesięczne (do 12, od najnowszego): ich "
                    + "liczby (obszary ze statusami) i pełna analiza AI (działania, lekcje, pytania).", Map.of()),
            new ToolSpec("get_food_patterns", "Wzorzec diety policzony przez kod z logów posiłków: jak często "
                    + "jedzone są grupy produktów (dni/tydzień, udział kcal i białka, przykłady), grupy nieobecne, "
                    + "pokrycie logów, pewność i najczęstsze produkty nieprzypisane do grup (możesz je sam "
                    + "przypisać). days: 30 = ostatnie 30 dni okresu, 90 = cała historia.",
                         Map.of("days", Map.of("type", "integer", "enum", List.of(30, 90)))),
            new ToolSpec("get_supplements", "Suplementy i leki użytkownika (okresy brania z dawkami, od kiedy, do "
                    + "kiedy, ile miesięcy), efekt na badania (wynik przed i po, werdykt kodu), wcześniejsze "
                    + "zalecenia z decyzjami użytkownika (biorę / nie biorę / później) i niespójności do wyjaśnienia.",
                         Map.of()),
            new ToolSpec("get_wellbeing", "Tygodniowe ankiety samopoczucia użytkownika (od najnowszej): WHO-5 "
                    + "(0-100, pytania o ostatni tydzień) z odpowiedziami na 5 pytań, stres, energia, jakość snu i "
                    + "obciążenie cukrzycą (0-10), źródła stresu cukrzycowego, wydarzenia, gorsze dni, notatka. "
                    + "weeks = ile ostatnich tygodni do końca okresu.",
                         Map.of("weeks", Map.of("type", "integer", "enum", List.of(4, 12, 26)))),
            new ToolSpec("get_notes", "Notatki użytkownika z Nightscout (Note, Exercise, Announcement) i z "
                    + "kalkulatora, od najstarszej: czas, źródło, tekst. To jego kanał komunikacji z Tobą, ale większość wpisów dodaje "
                    + "automatycznie AndroidAPS (traktuj jako dane o zdarzeniach): szukaj w "
                    + "nich pytań do Ciebie i informacji, które zmieniają wnioski (choroba, alkohol, stres, podróż, "
                    + "zmiana leków, sprzęt). Domyślnie okres raportu; historia sięga 90 dni.",
                         Map.of("days", DAYS)));

    private final HealthData data;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                                                          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public HealthReportTools(HealthData data) {
        this.data = data;
    }

    @Override
    public String execute(String name, JsonNode input) throws Exception {
        Object result = switch (name) {
            case "get_daily_data" -> DailyHealthTable.rows(data, from(input), data.period()
                                                                                .to());
            case "compare_days" -> DailyHealthTable.compare(DailyHealthTable.rows(data, from(input), data.period()
                                                                                                       .to()),
                                                            input.path("metric")
                                                                 .asText(), input.path("op")
                                                                                 .asText(), input.path("threshold")
                                                                                                 .asDouble(),
                                                            input.path("outcome")
                                                                 .asText(), input.path("lag_days")
                                                                                 .asInt());
            case "get_factor_effects" -> factors(input.path("scope")
                                                      .asText("okres"));
            case "get_activity_by_hour" -> pl.diabetes.calculator.report.metrics.ActivityByHour.profile(
                    data.wearable(), from(input), data.period()
                                                      .to());
            case "get_weekly_reports" -> weekly();
            case "get_health_records" -> records();
            case "get_previous_monthly" -> previousMonthly();
            case "get_food_patterns" -> foodPatterns(input.path("days")
                                                          .asInt(90));
            case "get_supplements" -> supplements();
            case "get_wellbeing" -> wellbeing(input.path("weeks")
                                                   .asInt(12));
            case "get_notes" -> notes(data, from(input));
            default -> throw new IllegalArgumentException("nieznane narzędzie " + name);
        };
        return mapper.writeValueAsString(result);
    }

    /** User notes (Nightscout and calculator) from {@code from} to the period end, oldest first, local time. */
    public static List<Map<String, Object>> notes(HealthData data, LocalDate from) {
        var zone = data.report()
                       .zone();
        long start = from.atStartOfDay(zone)
                         .toInstant()
                         .toEpochMilli();
        long end = data.period()
                       .end(zone)
                       .toEpochMilli();
        return data.report()
                   .notes()
                   .stream()
                   .filter(n -> n.time()
                                 .toEpochMilli() >= start && n.time()
                                                              .toEpochMilli() < end)
                   .map(n -> {
                       Map<String, Object> m = new LinkedHashMap<>();
                       m.put("czas", n.time()
                                      .atZone(zone)
                                      .toLocalDateTime()
                                      .toString());
                       m.put("zrodlo", n.source());
                       m.put("tekst", n.text());
                       return m;
                   })
                   .toList();
    }

    private LocalDate from(JsonNode input) {
        int days = input.path("days")
                        .asInt(data.period()
                                   .days());
        days = Math.max(7, Math.min(HealthDataLoader.BASELINE_DAYS, days));
        return data.period()
                   .to()
                   .minusDays(days - 1L);
    }

    private Object factors(String scope) {
        var zone = data.report()
                       .zone();
        long to = data.period()
                      .end(zone)
                      .toEpochMilli();
        long from = "historia".equals(scope) ? data.report()
                                                   .historyStart()
                                                   .toEpochMilli() : data.period()
                                                                         .start(zone)
                                                                         .toEpochMilli();
        FactorAnalyzer.FactorAnalysis a = FactorAnalyzer.analyze(data.report(), from, to);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("dni", a.days());
        r.put("istotne", a.significant());
        r.put("najwiekszeRoznice", a.all()
                                    .stream()
                                    .filter(e -> e.difference() != null && !e.significant())
                                    .sorted((x, y) -> Double.compare(Math.abs(y.difference()),
                                                                     Math.abs(x.difference())))
                                    .limit(15)
                                    .toList());
        r.put("niedostepne", a.unavailable());
        return r;
    }

    private Object weekly() {
        if (data.weeklyReports()
                .isEmpty()) {
            return "Brak raportów tygodniowych z ostatnich 12 tygodni.";
        }
        return data.weeklyReports()
                   .stream()
                   .map(r -> {
                       Map<String, Object> row = new LinkedHashMap<>();
                       row.put("data", r.getReportDate());
                       row.put("status", r.getStatus());
                       row.put("analiza", json(r.getAnalysisJson()));
                       row.put("odpowiedziUzytkownika", json(r.getAnswersJson()));
                       return row;
                   })
                   .toList();
    }

    private Object records() {
        return data.records()
                   .stream()
                   .filter(r -> r.getType() != null)
                   .sorted(java.util.Comparator.comparing(HealthRecord::getDate,
                                                          java.util.Comparator.nullsFirst(
                                                                  java.util.Comparator.naturalOrder())))
                   .map(r -> {
                       Map<String, Object> row = new LinkedHashMap<>();
                       row.put("data", r.getDate());
                       if (r.getPartOfDay() != null) {
                           row.put("poraDnia", r.getPartOfDay());
                       }
                       row.put("badanie", r.displayLabel());
                       if (r.getType() == pl.diabetes.calculator.model.entity.HealthRecordType.CUSTOM) {
                           row.put("spozaKatalogu", true);
                       }
                       row.put("wartosc", r.getValue());
                       if (r.getQualifier() != null) {
                           // the lab gave only a bound: "wartosc" is the bound, not the exact result
                           row.put("wynikZLaboratorium", r.valueText());
                       }
                       if (r.getTextValue() != null) {
                           row.put("wynikOpisowy", r.getTextValue());
                       }
                       row.put("jednostka", r.getUnit());
                       row.put("uwagi", r.getNote());
                       return row;
                   })
                   .toList();
    }

    private Object foodPatterns(int days) {
        java.time.LocalDate to = data.period()
                                     .to();
        java.time.LocalDate from = days <= 30 ? to.minusDays(29) : data.report()
                                                                       .historyStart()
                                                                       .atZone(data.report()
                                                                                   .zone())
                                                                       .toLocalDate();
        return FoodPatternAnalyzer.analyze(data.report()
                                               .meals(), data.report()
                                                             .zone(), from, to);
    }

    private Object supplements() {
        NutritionSummary n = NutritionSummary.analyze(data);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("supplements", n.supplements());
        result.put("effects", n.effects());
        result.put("pastRecommendations", n.pastRecommendations());
        result.put("suspicions", n.suspicions());
        result.put("lowSunSeason", n.lowSunSeason());
        return result;
    }

    private Object previousMonthly() {
        if (data.previousMonthly()
                .isEmpty()) {
            return "To pierwszy raport miesięczny.";
        }
        return data.previousMonthly()
                   .stream()
                   .map((MonthlyHealthReport r) -> {
                       Map<String, Object> row = new LinkedHashMap<>();
                       row.put("od", r.getPeriodFrom());
                       row.put("do", r.getPeriodTo());
                       row.put("obszary", json(r.getSummaryJson()) instanceof JsonNode n ? n.path("scorecard")
                               : null);
                       row.put("analiza", json(r.getAnalysisJson()));
                       row.put("pytaniaIOdpowiedzi", pl.diabetes.calculator.report.ReportAnswerService.withAnswers(r));
                       return row;
                   })
                   .toList();
    }

    private Object json(String text) {
        if (text == null) {
            return null;
        }
        try {
            return mapper.readTree(text);
        } catch (Exception e) {
            return text;
        }
    }

    private Object wellbeing(int weeks) {
        LocalDate last = data.period()
                                       .to()
                                       .with(java.time.temporal.TemporalAdjusters.previousOrSame(
                                               java.time.DayOfWeek.MONDAY));
        LocalDate first = last.minusWeeks(Math.max(1, Math.min(26, weeks)) - 1L);
        List<WellbeingCheckin> all = data.report()
                                         .wellbeing() == null ? List.of() : data.report()
                                                                                .wellbeing();
        return all.stream()
                  .filter(c -> !c.getWeekStart()
                                 .isBefore(first) && !c.getWeekStart()
                                                       .isAfter(last))
                  .sorted(java.util.Comparator.comparing(WellbeingCheckin::getWeekStart)
                                              .reversed())
                  .map(c -> {
                      Map<String, Object> m = new LinkedHashMap<>();
                      m.put("tydzien", c.getWeekStart() + " – " + c.weekEnd());
                      m.put("who5", c.who5Score());
                      m.put("who5Pytania", c.getWho5());
                      m.put("stres", c.getStress());
                      m.put("energia", c.getEnergy());
                      m.put("jakoscSnu", c.getSleepQuality());
                      m.put("obciazenieCukrzyca", c.getDiabetesBurden());
                      m.put("zrodlaStresuCukrzycowego", WellbeingCodes.labels(c.getDistressSources(),
                                                                              WellbeingCodes.DISTRESS));
                      m.put("wydarzenia", WellbeingCodes.labels(c.getTags(), WellbeingCodes.TAGS));
                      m.put("gorszeDni", c.getWorseDays() == null ? List.of() : c.getWorseDays()
                                                                                 .stream()
                                                                                 .map(Object::toString)
                                                                                 .toList());
                      m.put("notatka", c.getNote());
                      return m;
                  })
                  .toList();
    }
}
