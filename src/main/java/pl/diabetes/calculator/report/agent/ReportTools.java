package pl.diabetes.calculator.report.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.ReportAnswerService;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.data.InsulinDelivery;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.FactorAnalyzer;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator.GlucoseEvent;
import pl.diabetes.calculator.report.metrics.MealImpactAnalyzer;
import pl.diabetes.calculator.report.metrics.MealOutcome;
import pl.diabetes.calculator.report.metrics.ReportAnalysis;
import pl.diabetes.calculator.report.metrics.Stats;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The agent's tools. Every answer is computed in Java from the loaded data and returned as JSON; the model never sees
 * raw CGM series longer than one day.
 */
public class ReportTools {

    public record ToolSpec(String name, String description, Map<String, Object> properties) {
    }

    private static final long HOUR = 3_600_000L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int MAX_ROWS = 60;

    private static final Map<String, Object> PERIOD = Map.of("type", "string", "enum",
                                                             List.of("tydzien", "4tygodnie", "historia"),
                                                             "description",
                                                             "tydzien = ostatnie 7 dni, 4tygodnie = 28 dni, historia = cała dostępna historia (do 90 dni)");

    public static final List<ToolSpec> SPECS = List.of(
            new ToolSpec("get_day_details",
                         "Przebieg jednego dnia godzina po godzinie: średnia/min/max glikemii, insulina (bolus, SMB, baza podana vs planowana), z pętli AAPS: IOB, IOB z bazy, COB, aktywność insuliny, suma odchyleń (Dev) i status pętli, gdy nie była zamknięta, kroki i tętno z zegarka (średnie i max), posiłki z wynikami, zdarzenia hipo/hiper, cele tymczasowe, zmiany wkłucia/profilu, notatki.",
                         Map.of("date", Map.of("type", "string", "description", "data YYYY-MM-DD"))),
            new ToolSpec("get_hourly_pattern",
                         "Percentyle glikemii (5/25/50/75/95) dla każdej godziny doby w wybranym okresie.",
                         Map.of("period", PERIOD)),
            new ToolSpec("get_meal_outcomes",
                         "Lista posiłków z wynikami: start, IOB i COB na starcie, wzrost do szczytu, późny wzrost (tłuszcz/białko), hipo/hiper w 5 h, insulina, pre-bolus, węglowodany efektywne/zalogowane, skład.",
                         Map.of("period", PERIOD, "window", Map.of("type", "string", "enum",
                                                                   List.of("wszystkie", "śniadanie", "obiad",
                                                                           "kolacja", "późno")),
                                "only_problems", Map.of("type", "boolean", "description",
                                                        "tylko posiłki z hipo, hiper lub stosunkiem węglowodanów poza 0,7-1,3"))),
            new ToolSpec("get_food_impact",
                         "Ranking produktów (min. 3 posiłki w historii) wg podejrzenia złego liczenia węglowodanów, albo wszystkie wystąpienia jednego produktu.",
                         Map.of("food", Map.of("type", List.of("string", "null"), "description",
                                               "nazwa produktu lub null dla rankingu"))),
            new ToolSpec("get_meal_timing_analysis",
                         "Wpływ pory i sposobu jedzenia: wyniki wg 2-godzinnych przedziałów, pory dnia, WBT, wielkości posiłku, kcal, IG, pre-bolusa, podjadania, źródła wpisu; leczenieHipo: jedzenie w czasie hipo (godzina, gramy, produkty, najniższa glikemia, glikemia po 1 h).",
                         Map.of()),
            new ToolSpec("get_wbt_calibration",
                         "WBT wysyłane do AAPS jako węglowodany rozłożone (eCarbs): obecne reguły i klucze application.yml wbt-ecarbs.*, poprzednie reguły, posiłki z WBT 28 dni przed zmianą i po niej wg liczby WBT (hipo w 6 h, COB pętli przy hipo, najwyższe COB w 6 h, wzrost 0-3 h i 3-6 h, insulina pętli ponad plan, hiper), dopasowanie modelu (factor, per-wbt, low-carb) do posiłków z 28 dni z resztami wg WBT i węglowodanów, sygnał kodu i propozycja zmiany.",
                         Map.of()),
            new ToolSpec("get_bolus_calibration",
                         "Dawka insuliny do posiłku liczona przez kalkulator (meal_bolus): wzór z obecnymi kluczami application.yml meal-bolus.*, liczba dawek w 28 dni, wyniki posiłków wg pory (część dawki fraction, hipo w 5 h, mediana wzrostu 0-3 h, efektywne / wpisane węglowodany) z sygnałem i propozycją, waga IOB (posiłki z wolnym IOB > 1 U i bez), ruch (kroki z godziny przed posiłkiem: posiłki ze zmniejszoną dawką, z 1000 krokami do progu i poniżej 1000 – hipo w 5 h, wzrost; sygnał i propozycje meal-bolus.activity-factor-*, steps-low), ostatnie 20 posiłków z dawką, jej rozpisaniem, podanym bolusem i wynikiem.",
                         Map.of()),
            new ToolSpec("get_factor_analysis",
                         "Czynniki dnia (wkłucie, sensor, zbiornik, weekend, aktywność, alkohol, choroba, stres, późna kolacja, procent profilu, ilość węglowodanów i WBT, gorszy dzień (samopoczucie) z tygodniowej ankiety) a TIR/średnia/CV/noc/na czczo. Bez parametru: wszystkie porównania; z parametrem: jeden czynnik i wartości dni.",
                         Map.of("factor", Map.of("type", List.of("string", "null"), "description",
                                                 "nazwa czynnika lub null"))),
            new ToolSpec("get_glucose_events",
                         "Epizody hipo (<70, <54) i hiper (>250) z kontekstem 3 h wcześniej: posiłki, bolusy, SMB, baza, cel tymczasowy, aktywność, dzień wkłucia, stan pętli AAPS na starcie, 1 h i 2 h wcześniej (IOB, IOB z bazy, COB, aktywność insuliny, Dev), ostatnia prognoza pętli (eventualBG, insulinReq) i status pętli.",
                         Map.of("type", Map.of("type", "string", "enum", List.of("hipo", "hiper", "wszystkie")),
                                "period", PERIOD)),
            new ToolSpec("get_settings_signals",
                         "Ustawienia godzina po godzinie (28 dni): cały profil (baza, IC, ISF, cel), sygnały bazy, IC i celu w przedziałach 1-godzinnych ze szczegółami każdej godziny, surowe godziny na czczo bez wygładzania, ISF (przy Dynamic ISF: nie dotyczy), zjawisko brzasku.",
                         Map.of("area", Map.of("type", "string", "enum", List.of("baza", "IC", "cel", "ISF",
                                                                                 "wszystkie")))),
            new ToolSpec("get_loop_state",
                         "Co robiła pętla AAPS (devicestatus): współczynnik autosens (SENS%) i ISF użyty przez pętlę (Dynamic ISF, VSENS) względem ISF profilu, IOB, IOB z bazy, COB, aktywność insuliny, odchylenie Dev (także tylko w chwilach na czczo) i % czasu w zamkniętej pętli – cały okres, każda godzina doby, ostatnie 14 dni dzień po dniu, sygnały (także sygnały bazy z przebiegów na czczo).",
                         Map.of()),
            new ToolSpec("get_wearable_data",
                         "Dane z zegarka dzień po dniu: kroki, minuty ćwiczeń, sen poprzedniej nocy (długość, pora, fazy, SpO2), tętno spoczynkowe i średnie, ciśnienie, waga, tkanka tłuszczowa, dystans, a z Samsung Health: wynik snu i wynik energii (0-100), czas aktywności, kalorie spalone i aktywne, piętra – razem z TIR/średnią/CV dnia i nocy.",
                         Map.of("period", PERIOD)),
            new ToolSpec("get_activity_by_hour",
                         "Kroki i tętno z zegarka wg godziny doby (średnio na dzień), tabela dzień po dniu (24 wartości tętna, kroków i minut aktywności z Samsung Health) i wg dnia tygodnia (kroki dziennie, tętno, podział na noc/rano/popołudnie/wieczór, najaktywniejsze godziny, najwyższe tętno). Kroki godzinowe bywają niedostępne (suma dzienna rozłożona równo) – wtedy porę ruchu oceniaj z tętna. Do łączenia pory ruchu z glikemią danej godziny (get_hourly_pattern) i porównań typu poniedziałki vs piątki.",
                         Map.of("period", PERIOD)),
            new ToolSpec("get_risk_details",
                         "Wskaźniki ryzyka z CGM (14 dni), wyniki badań, zaległe i brakujące badania, wiek, staż cukrzycy.",
                         Map.of()),
            new ToolSpec("get_notes", "Notatki użytkownika (notatki z kalkulatora i z Nightscout).",
                         Map.of("period", PERIOD)),
            new ToolSpec("get_previous_reports",
                         "Poprzednie raporty tygodniowe (najnowsze pierwsze, jeden na datę): podsumowanie, zmiana ustawień tygodnia (zmianaTygodnia), działania (actions) i ich rozliczenie (progress), sugestie ustawień, ustalenia o posiłkach, wskazówki, obserwacje, pytania z odpowiedziami i liczby tygodnia – żeby ocenić, czy sugestie pomogły.",
                         Map.of("count", Map.of("type", "integer", "description", "ile raportów, 1-8"))));

    private final ReportData data;
    private final ReportAnalysis analysis;
    private final List<WeeklyReport> previousReports;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                                                          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public ReportTools(ReportData data, ReportAnalysis analysis, List<WeeklyReport> previousReports) {
        this.data = data;
        this.analysis = analysis;
        this.previousReports = previousReports;
    }

    public String execute(String name, JsonNode input) throws Exception {
        Object result = switch (name) {
            case "get_day_details" -> dayDetails(LocalDate.parse(input.path("date")
                                                                      .asText()));
            case "get_hourly_pattern" -> GlucoseMetricsCalculator.hourly(data, periodStart(input), data.endMillis());
            case "get_meal_outcomes" -> mealOutcomes(input);
            case "get_food_impact" -> foodImpact(text(input, "food"));
            case "get_meal_timing_analysis" -> timing();
            case "get_wbt_calibration" -> analysis.wbtCalibration();
            case "get_bolus_calibration" -> analysis.bolusCalibration();
            case "get_factor_analysis" -> factors(text(input, "factor"));
            case "get_glucose_events" -> events(input.path("type")
                                                     .asText("wszystkie"), periodStart(input));
            case "get_settings_signals" -> settings(input.path("area")
                                                         .asText("wszystkie"));
            case "get_loop_state" -> analysis.loop();
            case "get_wearable_data" -> wearable(periodStart(input));
            case "get_activity_by_hour" -> pl.diabetes.calculator.report.metrics.ActivityByHour.profile(
                    data.wearable(), data.localDate(periodStart(input)), data.localDate(data.endMillis() - 1));
            case "get_risk_details" -> analysis.risk();
            case "get_notes" -> data.notes()
                                    .stream()
                                    .filter(n -> n.time()
                                                  .toEpochMilli() >= periodStart(input))
                                    .toList();
            case "get_previous_reports" -> previous(input.path("count")
                                                         .asInt(4));
            default -> throw new IllegalArgumentException("Nieznane narzędzie: " + name);
        };
        return mapper.writeValueAsString(result);
    }

    private static String text(JsonNode input, String field) {
        JsonNode node = input.get(field);
        return node == null || node.isNull() || node.asText()
                                                    .isBlank() ? null : node.asText();
    }

    private long periodStart(JsonNode input) {
        String period = input.path("period")
                             .asText("tydzien");
        return switch (period) {
            case "4tygodnie" -> Math.max(data.historyStartMillis(), data.endMillis() - 28 * ReportData.DAY);
            case "historia" -> data.historyStartMillis();
            default -> data.weekStartMillis();
        };
    }

    private String time(long millis) {
        return TIME.format(Instant.ofEpochMilli(millis)
                                  .atZone(data.zone()));
    }

    private Map<String, Object> dayDetails(LocalDate day) {
        long start = data.startOfDay(day);
        long end = data.startOfDay(day.plusDays(1));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("data", day.toString());
        result.put("podsumowanie", GlucoseMetricsCalculator.days(data, start, end));
        List<Map<String, Object>> hours = new ArrayList<>();
        pl.diabetes.calculator.model.entity.WearableDaily watchDay = data.wearable()
                                                                         .stream()
                                                                         .filter(w -> day.equals(w.getDate()))
                                                                         .findFirst()
                                                                         .orElse(null);
        pl.diabetes.calculator.model.WearableHour[] watch = pl.diabetes.calculator.report.metrics.ActivityByHour.day(
                watchDay);
        boolean flatSteps = pl.diabetes.calculator.report.metrics.ActivityByHour.flatSteps(watchDay);
        for (int h = 0; h < 24; h++) {
            long hs = data.atHour(day, h);
            long he = h == 23 ? end : data.atHour(day, h + 1);
            int[] v = data.glucose()
                          .values(hs, he);
            InsulinDelivery.Sum insulin = data.insulin()
                                              .sum(hs, he);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("godz", h);
            row.put("bgSr", v.length == 0 ? null : Stats.r1(Stats.mean(Stats.toArray(v))));
            row.put("bgMin", v.length == 0 ? null : java.util.Arrays.stream(v)
                                                                   .min()
                                                                   .getAsInt());
            row.put("bgMax", v.length == 0 ? null : java.util.Arrays.stream(v)
                                                                   .max()
                                                                   .getAsInt());
            row.put("bolus", Stats.r2(insulin.bolus));
            row.put("smb", Stats.r2(insulin.smb));
            row.put("bazaPodana", Stats.r2(insulin.delivered));
            row.put("bazaPlan", Stats.r2(insulin.scheduled));
            loopHour(row, data.loopBetween(hs, he));
            if (watch[h] != null) {
                if (!flatSteps) {
                    row.put("kroki", watch[h].steps());
                }
                row.put("tetno", watch[h].hrAvg());
                row.put("tetnoMax", watch[h].hrMax());
                if (watch[h].activeMinutes() != null) {
                    row.put("aktywneMin", watch[h].activeMinutes());
                }
            }
            hours.add(row);
        }
        result.put("godziny", hours);
        if (flatSteps) {
            result.put("krokiGodzinowe", "niedostępne: zegarek podał sumę dzienną rozłożoną równo na godziny; porę "
                    + "ruchu oceniaj z tętna");
        }
        result.put("posilki", analysis.meals()
                                      .outcomes()
                                      .stream()
                                      .filter(m -> m.startMillis() >= start && m.startMillis() < end)
                                      .toList());
        result.put("zdarzenia", GlucoseMetricsCalculator.events(data.glucose(), start, end, data.zone()));
        result.put("inne", data.treatments()
                               .stream()
                               .filter(t -> t.getDate() != null && t.getDate() >= start && t.getDate() < end && (t.is(
                                       "Temporary Target") || t.is("Profile Switch") || t.is("Site Change")
                                       || t.is("Insulin Change") || t.is("Sensor Change") || t.is("Exercise")
                                       || t.is("Note") || t.is("OpenAPS Offline")))
                               .map(this::describe)
                               .toList());
        return result;
    }

    /** IOB, COB, activity, deviation and a non-closed loop status of one hour (nothing outside loop-days). */
    private static void loopHour(Map<String, Object> row, List<LoopState> states) {
        List<LoopState> runs = states.stream()
                                     .filter(LoopState::isLoopRun)
                                     .toList();
        if (!runs.isEmpty()) {
            row.put("iobSr", Stats.r2(Stats.mean(values(runs, LoopState::iob))));
            row.put("iobBazaSr", Stats.r2(Stats.mean(values(runs, LoopState::basalIob))));
            row.put("cobSr", Stats.r1(Stats.mean(values(runs, LoopState::cob))));
            row.put("aktywnoscUh", Stats.r2(Stats.mean(values(runs, LoopState::activityPerHour))));
            List<Double> dev = values(runs, LoopState::deviation);
            row.put("devSuma", dev.isEmpty() ? null : Stats.r1(dev.stream()
                                                                  .mapToDouble(Double::doubleValue)
                                                                  .sum()));
        }
        Map<String, Long> other = new LinkedHashMap<>();
        states.stream()
              .map(LoopState::pumpStatus)
              .filter(st -> st != null && !LoopState.CLOSED_LOOP.equals(st))
              .forEach(st -> other.merge(st, 1L, Long::sum));
        if (!other.isEmpty()) {
            row.put("statusPetli", other.entrySet()
                                        .stream()
                                        .map(e -> e.getKey() + " ~" + e.getValue() * 5 + " min")
                                        .toList());
        }
    }

    private static List<Double> values(List<LoopState> runs, java.util.function.Function<LoopState, Double> field) {
        return runs.stream()
                   .map(field)
                   .filter(java.util.Objects::nonNull)
                   .toList();
    }

    /** The loop's view at {@code time}: IOB, basal IOB, COB, activity, deviation; null without a run nearby. */
    private Map<String, Object> loopView(long time) {
        LoopState l = data.loopAt(time);
        if (l == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("czas", time(l.time()));
        m.put("iob", Stats.r2(l.iob()));
        m.put("iobBaza", Stats.r2(l.basalIob()));
        m.put("cob", Stats.r1(l.cob()));
        m.put("aktywnoscUh", Stats.r2(l.activityPerHour()));
        m.put("dev", l.deviation());
        return m;
    }

    private String describe(Treatment t) {
        StringBuilder sb = new StringBuilder(time(t.getDate())).append(' ')
                                                               .append(t.getEventType());
        if (t.getReason() != null) {
            sb.append(" ")
              .append(t.getReason());
        }
        if (t.getTargetBottom() != null) {
            sb.append(" cel ")
              .append(t.getTargetBottom()
                       .intValue());
        }
        if (t.getProfile() != null) {
            sb.append(" ")
              .append(t.getProfile());
        }
        if (t.durationMillis() > 0) {
            sb.append(" ")
              .append(t.durationMillis() / 60_000)
              .append(" min");
        }
        if (t.getNotes() != null && !t.getNotes()
                                      .isBlank()) {
            sb.append(" \"")
              .append(t.getNotes())
              .append('"');
        }
        return sb.toString();
    }

    private List<MealOutcome> mealOutcomes(JsonNode input) {
        long from = periodStart(input);
        String window = input.path("window")
                             .asText("wszystkie");
        boolean onlyProblems = input.path("only_problems")
                                    .asBoolean(false);
        List<MealOutcome> list = analysis.meals()
                                         .outcomes()
                                         .stream()
                                         .filter(m -> m.startMillis() >= from)
                                         .filter(m -> "wszystkie".equals(window) || m.window()
                                                                                     .equals(window))
                                         .filter(m -> !onlyProblems || m.hypo() || m.hyper() || (m.carbRatio() != null
                                                 && (m.carbRatio() > 1.3 || m.carbRatio() < 0.7)))
                                         .toList();
        return list.size() > MAX_ROWS ? list.subList(list.size() - MAX_ROWS, list.size()) : list;
    }

    private Object foodImpact(String food) {
        if (food == null) {
            return analysis.meals()
                           .foods();
        }
        String key = pl.diabetes.calculator.report.data.FoodPortion.key(food);
        List<Long> starts = data.meals()
                                .stream()
                                .filter(m -> m.foods()
                                              .stream()
                                              .anyMatch(f -> f.key()
                                                              .contains(key)))
                                .map(MealEpisode::start)
                                .toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("produkt", food);
        result.put("podsumowanie", analysis.meals()
                                           .foods()
                                           .stream()
                                           .filter(f -> pl.diabetes.calculator.report.data.FoodPortion.key(f.food())
                                                                                                         .contains(key))
                                           .toList());
        result.put("posilki", analysis.meals()
                                      .outcomes()
                                      .stream()
                                      .filter(o -> starts.contains(o.startMillis()))
                                      .toList());
        return result;
    }

    private Map<String, Object> timing() {
        MealImpactAnalyzer.MealAnalysis m = analysis.meals();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("wgPoryDnia", m.byWindow());
        result.put("wgGodziny", m.byHour());
        result.put("wgWBT", m.byFatProtein());
        result.put("wgWielkosci", m.bySize());
        result.put("wgKcal", m.byEnergy());
        result.put("wgIG", m.byGi());
        result.put("wgPreBolusa", m.byPrebolus());
        result.put("podjadanie", m.snacks());
        result.put("wgZrodla", m.bySource());
        result.put("leczenieHipo", m.hypoTreatments()
                                    .size() > MAX_ROWS ? m.hypoTreatments()
                                                          .subList(m.hypoTreatments()
                                                                    .size() - MAX_ROWS, m.hypoTreatments()
                                                                                         .size())
                : m.hypoTreatments());
        result.put("uwaga", "peak = wzrost w 0-3 h, late = wzrost w 3-6 h, carbRatio = węglowodany efektywne/zalogowane");
        return result;
    }

    private Object factors(String factor) {
        FactorAnalyzer.FactorAnalysis f = analysis.factors();
        if (factor == null) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("dni", f.days());
            result.put("niedostepne", f.unavailable());
            result.put("porownania", f.all());
            return result;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("czynnik", factor);
        result.put("porownania", f.all()
                                  .stream()
                                  .filter(e -> e.factor()
                                                .equalsIgnoreCase(factor))
                                  .toList());
        result.put("dni", FactorAnalyzer.days(data, data.historyStartMillis(), data.endMillis())
                                        .stream()
                                        .map(d -> Map.of("data", d.date(), "wartosc", String.valueOf(d.features()
                                                                                                      .get(factor)),
                                                         "wyniki", d.outcomes()))
                                        .toList());
        return result;
    }

    private List<Map<String, Object>> events(String type, long from) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (GlucoseEvent e : GlucoseMetricsCalculator.events(data.glucose(), from, data.endMillis(), data.zone())) {
            if (!"wszystkie".equals(type) && !e.type()
                                               .startsWith(type)) {
                continue;
            }
            long s = e.startMillis();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("zdarzenie", e);
            InsulinDelivery.Sum before = data.insulin()
                                             .sum(s - 3 * HOUR, s);
            row.put("insulina3hPrzed", Map.of("bolus", Stats.r2(before.bolus), "smb", Stats.r2(before.smb),
                                              "bazaPodana", Stats.r2(before.delivered), "bazaPlan",
                                              Stats.r2(before.scheduled)));
            Map<String, Object> loop = new LinkedHashMap<>();
            loop.put("start", loopView(s));
            loop.put("1hPrzed", loopView(s - HOUR));
            loop.put("2hPrzed", loopView(s - 2 * HOUR));
            LoopState last = data.loopAt(s);
            if (last != null) {
                loop.put("eventualBG", last.eventualBg());
                loop.put("insulinReq", last.insulinReq());
            }
            List<String> statuses = data.loopBetween(s - 3 * HOUR, s + 1)
                                        .stream()
                                        .map(LoopState::pumpStatus)
                                        .filter(st -> st != null && !LoopState.CLOSED_LOOP.equals(st))
                                        .distinct()
                                        .toList();
            if (!statuses.isEmpty()) {
                loop.put("statusPetli3hPrzed", statuses);
            }
            if (loop.values()
                    .stream()
                    .anyMatch(java.util.Objects::nonNull)) {
                row.put("petla", loop);
            }
            row.put("posilki5hPrzed", analysis.meals()
                                              .outcomes()
                                              .stream()
                                              .filter(m -> m.startMillis() > s - 5 * HOUR && m.startMillis() <= s)
                                              .map(m -> m.time() + " " + m.carbs() + " g (+" + m.extendedCarbs()
                                                      + " g WBT) " + m.foods())
                                              .toList());
            row.put("inne3hPrzed", data.treatments()
                                       .stream()
                                       .filter(t -> t.getDate() != null && t.getDate() > s - 3 * HOUR
                                               && t.getDate() <= s && (t.is("Temporary Target") || t.is("Exercise")
                                               || t.is("Profile Switch") || t.is("Site Change")
                                               || t.is("OpenAPS Offline")))
                                       .map(this::describe)
                                       .toList());
            result.add(row);
            if (result.size() >= MAX_ROWS) {
                break;
            }
        }
        return result;
    }

    private Object wearable(long from) {
        if (data.wearable()
                .isEmpty()) {
            return "Brak danych z zegarka: aplikacja na telefonie nie przesłała jeszcze danych z Health Connect.";
        }
        Map<String, Map<String, Double>> outcomes = new java.util.HashMap<>();
        FactorAnalyzer.days(data, from, data.endMillis())
                      .forEach(d -> outcomes.put(d.date(), d.outcomes()));
        java.time.LocalDate first = data.localDate(from);
        return data.wearable()
                   .stream()
                   .filter(w -> !w.getDate()
                                  .isBefore(first))
                   .map(w -> {
                       Map<String, Object> row = new LinkedHashMap<>();
                       row.put("data", w.getDate()
                                        .toString());
                       row.put("kroki", w.getSteps());
                       row.put("cwiczeniaMin", w.getExerciseMinutes());
                       row.put("senPoprzedniejNocyH", w.getSleepMinutes() == null ? null
                               : Stats.r1(w.getSleepMinutes() / 60.0));
                       row.put("zasniecie", w.getSleepStart() == null ? null : w.getSleepStart()
                                                                               .toString());
                       row.put("pobudka", w.getSleepEnd() == null ? null : w.getSleepEnd()
                                                                         .toString());
                       row.put("senGlebokiMin", w.getDeepSleepMinutes());
                       row.put("senRemMin", w.getRemSleepMinutes());
                       row.put("senPlytkiMin", w.getLightSleepMinutes());
                       row.put("czuwanieWNocyMin", w.getAwakeMinutes());
                       row.put("spo2SredniaNoc", w.getSpo2Avg());
                       row.put("spo2MinNoc", w.getSpo2Min());
                       row.put("dystansKm", w.getDistanceKm());
                       row.put("wynikSnu", w.getSleepScore());
                       row.put("wynikEnergii", w.getEnergyScore());
                       row.put("czasAktywnosciMin", w.getActiveMinutes());
                       row.put("kalorieSpalone", w.getCaloriesTotal());
                       row.put("kalorieAktywne", w.getActiveCalories());
                       row.put("pietra", w.getFloors());
                       row.put("tetnoSpoczynkowe", w.getRestingHeartRate());
                       row.put("tetnoSrednie", w.getAvgHeartRate());
                       row.put("cisnienie", w.getBpSystolic() == null ? null
                               : w.getBpSystolic() + "/" + w.getBpDiastolic());
                       row.put("wagaKg", w.getWeightKg());
                       row.put("tkankaTluszczowaPct", w.getBodyFatPct());
                       row.put("glikemia", outcomes.get(w.getDate()
                                                         .toString()));
                       return row;
                   })
                   .toList();
    }

    private Object settings(String area) {
        var s = analysis.settings();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("okresDni", pl.diabetes.calculator.report.metrics.ReportAnalyzer.SETTINGS_DAYS);
        result.put("dynamicIsf", s.dynamicIsf());
        result.put("profil", analysis.agentProfile());
        result.put("godzinowo", s.hours());
        result.put("sygnaly", s.signals()
                               .stream()
                               .filter(x -> "wszystkie".equals(area) || x.area()
                                                                         .equals(area))
                               .toList());
        if ("baza".equals(area) || "wszystkie".equals(area)) {
            result.put("bazaNaCzczoBezWygladzania", s.basalHours());
            result.put("brzask", Map.of("medianaWzrostu3do7", String.valueOf(s.dawnRise()), "nocy", s.dawnNights()));
        }
        result.put("uwaga", "Sygnały godziny h łączą godziny h-1, h, h+1. Baza: zmiana działa z opóźnieniem ok. 1 h "
                + "(szczyt insuliny), więc wzorzec o godzinie h zmieniaj od h-1. Cel w mg/dl.");
        return result;
    }

    private List<Map<String, Object>> previous(int count) throws Exception {
        List<Map<String, Object>> result = new ArrayList<>();
        // what the first message already carries is not repeated (WeeklyReportService: <poprzedni_raport> = actions,
        // progress and settings of the newest sent report; <juz_mowilem> = tips of the 2 newest reports with analysis)
        WeeklyReport ledger = previousReports.stream()
                                             .filter(r -> r.getStatus() == WeeklyReport.Status.SENT
                                                     && r.getAnalysisJson() != null)
                                             .findFirst()
                                             .orElse(null);
        java.util.Set<WeeklyReport> tipsSaid = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        tipsSaid.addAll(previousReports.stream()
                                                                                      .filter(r -> r.getAnalysisJson() != null)
                                                                                      .limit(2)
                                                                                      .toList());
        for (WeeklyReport r : previousReports.subList(0, Math.min(Math.max(1, Math.min(8, count)),
                                                                  previousReports.size()))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("data", String.valueOf(r.getReportDate()));
            row.put("status", r.getStatus());
            if (r.getAnalysisJson() != null) {
                JsonNode a = mapper.readTree(r.getAnalysisJson());
                row.put("podsumowanie", a.path("summary")
                                         .asText());
                row.put("zmianaTygodnia", a.path("weeklyChange"));
                if (r == ledger) {
                    row.put("dzialaniaRozliczenieRekomendacje", "jak w <poprzedni_raport>");
                } else {
                    row.put("dzialania", a.path("actions"));
                    row.put("rozliczenie", a.path("progress"));
                    row.put("rekomendacjeUstawien", a.path("settingsRecommendations"));
                }
                row.put("posilki", a.path("mealFindings"));
                if (tipsSaid.contains(r)) {
                    row.put("wskazowki", "jak w <juz_mowilem>");
                } else {
                    row.put("wskazowkiDieta", a.path("dietTips"));
                    row.put("wskazowkiInne", a.path("lifestyleTips"));
                }
                row.put("obserwacje", a.path("observations"));
                row.put("pytaniaIOdpowiedzi", ReportAnswerService.withAnswers(r));
            }
            if (r.getMetricsJson() != null) {
                JsonNode m = mapper.readTree(r.getMetricsJson());
                row.put("tydzien", m.path("tydzien"));
            }
            result.add(row);
        }
        return result;
    }
}
