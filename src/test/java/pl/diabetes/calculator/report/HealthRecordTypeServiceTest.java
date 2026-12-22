package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.controller.HealthRecordController;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.HealthRecordTypeService.TypeView;
import pl.diabetes.calculator.report.agent.AiAnalysis;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthRecordTypeServiceTest {

    private final WeeklyReportRepository repository = mock(WeeklyReportRepository.class);
    private final HealthRecordTypeService service = new HealthRecordTypeService(repository);

    private static WeeklyReport report(String analysisJson) {
        WeeklyReport r = new WeeklyReport();
        r.setStatus(WeeklyReport.Status.SENT);
        r.setAnalysisJson(analysisJson);
        return r;
    }

    private void reports(WeeklyReport... reports) {
        when(repository.findTop4ByStatusInOrderByCreatedAtDesc(any())).thenReturn(Arrays.asList(reports));
    }

    private List<String> codes() {
        return service.currentTypes()
                      .stream()
                      .map(TypeView::type)
                      .toList();
    }

    @Test
    void withoutReportOffersTheDefaultList() {
        reports();

        assertThat(codes()).containsExactly("HBA1C", "BP", "LDL", "HDL", "TG", "EGFR", "UACR", "WEIGHT", "TSH",
                                            "EYE_EXAM", "FOOT_EXAM");
    }

    @Test
    void reportPicksChecksAndHba1cIsAlwaysOffered() {
        reports(report("""
                {"checksToRecord":[{"type":"WAIST","reason":"stłuszczenie wątroby"},
                 {"type":"BP","reason":"nadciśnienie"},{"type":"EYE_EXAM","reason":""},
                 {"type":"MADE_UP","reason":"x"}]}"""));

        List<TypeView> types = service.currentTypes();

        assertThat(types).extracting(TypeView::type)
                         .containsExactly("HBA1C", "BP", "WAIST", "EYE_EXAM");
        assertThat(types.get(1)).isEqualTo(new TypeView("BP", "Ciśnienie tętnicze", "mmHg", null, null, true, true,
                                                        "nadciśnienie", true));
        assertThat(types.get(2)).isEqualTo(new TypeView("WAIST", "Obwód talii", "cm", 40.0, 200.0, true, false,
                                                        "stłuszczenie wątroby", true));
        assertThat(types.get(3)
                        .valueRequired()).isFalse();
        assertThat(types.get(3)
                        .reason()).isNull();
    }

    @Test
    void everyCatalogTypeHasAFrequencyAndDescription() {
        for (HealthRecordType t : HealthRecordType.catalog()) {
            assertThat(t.getFrequency()).as(t.name())
                                        .isNotBlank();
            assertThat(t.getDescription()).as(t.name())
                                          .isNotBlank();
        }
    }

    @Test
    void catalogListsEveryCheckAReportCanAskFor() {
        List<HealthRecordTypeService.CatalogEntry> catalog = service.catalog();

        assertThat(catalog).extracting(HealthRecordTypeService.CatalogEntry::type)
                           .containsExactlyElementsOf(HealthRecordType.codes());
        assertThat(catalog.get(1)).isEqualTo(new HealthRecordTypeService.CatalogEntry(
                "BP", "Ciśnienie tętnicze", "mmHg", HealthRecordType.BP_SYS.getFrequency(),
                HealthRecordType.BP_SYS.getDescription()));
        assertThat(catalog).filteredOn(e -> e.type()
                                             .equals("EYE_EXAM"))
                           .singleElement()
                           .satisfies(e -> assertThat(e.unit()).isNull());
    }

    @Test
    void formOffersTheWholeCatalogWithRecommendedFirst() {
        reports(report("{\"checksToRecord\":[{\"type\":\"WAIST\",\"reason\":\"r\"}]}"));

        List<TypeView> form = service.formTypes();

        List<String> expected = new java.util.ArrayList<>(HealthRecordType.codes());
        expected.add("CUSTOM");
        assertThat(form).extracting(TypeView::type)
                        .startsWith("HBA1C", "WAIST")
                        .endsWith("CUSTOM")
                        .containsExactlyInAnyOrderElementsOf(expected)
                        .doesNotHaveDuplicates();
        assertThat(form.get(form.size() - 1).custom()).isTrue();
        assertThat(form.subList(0, form.size() - 1)).noneMatch(TypeView::custom);
        assertThat(form.subList(0, 2)).allMatch(TypeView::recommended);
        assertThat(form.subList(2, form.size())).noneMatch(TypeView::recommended)
                                                .allMatch(t -> t.reason() == null);
    }

    @Test
    void reportWithoutChecksFallsBackToAnEarlierOne() {
        reports(report(null), report("{\"summary\":\"x\"}"), report("{\"checksToRecord\":[{\"type\":\"ALT\"}]}"));

        assertThat(codes()).containsExactly("HBA1C", "ALT");
    }

    @Test
    void formTypesListTheirUnits() {
        reports();
        List<TypeView> form = service.formTypes();

        assertThat(unitsOf(form, "MAGNESIUM")).containsExactly("mg/dl", "mmol/l");
        assertThat(unitsOf(form, "ALT")).containsExactly("U/l");
        assertThat(unitsOf(form, "EYE_EXAM")).isEmpty();
        assertThat(unitsOf(form, "BP")).containsExactly("mmHg");
        assertThat(unitsOf(form, "CUSTOM")).isEmpty();
    }

    private static List<String> unitsOf(List<TypeView> types, String type) {
        return types.stream()
                    .filter(t -> t.type()
                                  .equals(type))
                    .findFirst()
                    .orElseThrow()
                    .units();
    }

    @Test
    void labelsAreCapitalizedButAbbreviationsStay() {
        assertThat(HealthRecordTypeService.capitalize("masa ciała")).isEqualTo("Masa ciała");
        assertThat(HealthRecordTypeService.capitalize("eGFR")).isEqualTo("eGFR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void schemaOffersOnlyCatalogCodes() {
        Map<String, Object> props = (Map<String, Object>) AiAnalysis.SCHEMA.get("properties");
        Map<String, Object> items = (Map<String, Object>) ((Map<String, Object>) props.get("checksToRecord")).get(
                "items");
        Map<String, Object> type = (Map<String, Object>) ((Map<String, Object>) items.get("properties")).get("type");

        assertThat((List<String>) type.get("enum")).contains("BP", "WAIST", "HBA1C")
                                                   .doesNotContain("BP_SYS", "BP_DIA");
        assertThat((List<String>) AiAnalysis.SCHEMA.get("required")).contains("checksToRecord");
        assertThat(HealthRecordType.catalogDescription()).contains("WAIST – obwód talii", "BP – ciśnienie tętnicze");
    }

    @Test
    void endpointListsTypes() throws Exception {
        reports(report("{\"checksToRecord\":[{\"type\":\"WAIST\",\"reason\":\"r\"}]}"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new HealthRecordController(mock(HealthRecordRepository.class), service)).build();

        mvc.perform(get("/health-record/types"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$[1].type").value("WAIST"))
           .andExpect(jsonPath("$[1].unit").value("cm"))
           .andExpect(jsonPath("$[1].reason").value("r"))
           .andExpect(jsonPath("$[1].recommended").value(true))
           .andExpect(jsonPath("$.length()").value(HealthRecordType.codes()
                                                                     .size() + 1))
           .andExpect(jsonPath("$[2].recommended").value(false));
    }

    @Test
    void endpointListsTheWholeCatalog() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new HealthRecordController(mock(HealthRecordRepository.class), service)).build();

        mvc.perform(get("/health-record/catalog"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.length()").value(HealthRecordType.codes()
                                                                     .size()))
           .andExpect(jsonPath("$[0].type").value("HBA1C"))
           .andExpect(jsonPath("$[0].frequency").value("zalecane co 3 miesiące, minimalnie co 6"))
           .andExpect(jsonPath("$[0].description").isNotEmpty());
    }

    private static pl.diabetes.calculator.model.entity.MonthlyHealthReport monthly(java.time.Instant created,
                                                                                    String json) {
        var m = new pl.diabetes.calculator.model.entity.MonthlyHealthReport();
        m.setStatus(WeeklyReport.Status.SENT);
        m.setCreatedAt(created);
        m.setAnalysisJson(json);
        return m;
    }

    @Test
    void recentMonthlyReportAddsItsTestsAndTheWeeklyReasonWins() {
        var monthlyRepo = mock(pl.diabetes.calculator.repository.MonthlyHealthReportRepository.class);
        HealthRecordTypeService both = new HealthRecordTypeService(repository, monthlyRepo);
        reports(report("{\"checksToRecord\":[{\"type\":\"WAIST\",\"reason\":\"tygodniowy\"}]}"));
        when(monthlyRepo.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(
                java.util.Optional.of(monthly(java.time.Instant.now()
                                                               .minus(java.time.Duration.ofDays(10)), """
                        {"nutrition":{"testsToDo":[{"type":"FERRITIN","reason":"mało mięsa"},
                         {"type":"WAIST","reason":"miesięczny"},{"type":"CUSTOM","reason":"x"}]}}""")));

        List<TypeView> types = both.currentTypes();

        assertThat(types).extracting(TypeView::type)
                         .containsExactly("HBA1C", "WAIST", "FERRITIN");
        assertThat(types.get(1)
                        .reason()).isEqualTo("tygodniowy");
        assertThat(types.get(2)
                        .reason()).isEqualTo("przegląd zdrowia: mało mięsa");
    }

    @Test
    void oldOrBrokenMonthlyReportIsIgnored() {
        var monthlyRepo = mock(pl.diabetes.calculator.repository.MonthlyHealthReportRepository.class);
        HealthRecordTypeService both = new HealthRecordTypeService(repository, monthlyRepo);
        reports(report("{\"checksToRecord\":[{\"type\":\"WAIST\",\"reason\":\"r\"}]}"));
        when(monthlyRepo.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(
                java.util.Optional.of(monthly(java.time.Instant.now()
                                                               .minus(java.time.Duration.ofDays(90)),
                                              "{\"nutrition\":{\"testsToDo\":[{\"type\":\"FERRITIN\"}]}}")));

        assertThat(both.currentTypes()).extracting(TypeView::type)
                                       .containsExactly("HBA1C", "WAIST");

        when(monthlyRepo.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(
                java.util.Optional.of(monthly(java.time.Instant.now(), "{broken")));

        assertThat(both.currentTypes()).extracting(TypeView::type)
                                       .containsExactly("HBA1C", "WAIST");
    }

    private static pl.diabetes.calculator.model.entity.HealthRecord record(HealthRecordType type, java.time.LocalDate date,
                                                                          java.time.Instant createdAt) {
        var r = new pl.diabetes.calculator.model.entity.HealthRecord();
        r.setType(type);
        r.setValue(type.isValueRequired() ? type.getMin() : null);
        r.setDate(date);
        r.setCreatedAt(createdAt);
        return r;
    }

    private static List<String> recommended(List<TypeView> form) {
        return form.stream()
                   .filter(TypeView::recommended)
                   .map(TypeView::type)
                   .toList();
    }

    @Test
    void doneChecksLeaveTheRecommendedGroupButBloodPressureStays() {
        var records = mock(HealthRecordRepository.class);
        HealthRecordTypeService withRecords = new HealthRecordTypeService(repository, null, records);
        WeeklyReport sent = report("""
                {"checksToRecord":[{"type":"EGFR","reason":"nerki"},{"type":"BP","reason":"nadciśnienie"},
                 {"type":"WEIGHT","reason":""},{"type":"LDL","reason":"lipidy"},{"type":"TSH","reason":"tarczyca"}]}""");
        java.time.Instant sentAt = java.time.Instant.now()
                                                    .minus(java.time.Duration.ofDays(5));
        sent.setCreatedAt(sentAt);
        reports(sent);
        java.time.LocalDate today = java.time.LocalDate.now();
        when(records.findAllByOrderByDateDesc()).thenReturn(List.of(
                record(HealthRecordType.EGFR, today, java.time.Instant.now()),
                // lab done 2 weeks ago, entered after the report: done
                record(HealthRecordType.LDL, today.minusDays(14), java.time.Instant.now()),
                // a year-old result entered now does not count
                record(HealthRecordType.TSH, today.minusYears(1), java.time.Instant.now()),
                record(HealthRecordType.BP_SYS, today, java.time.Instant.now()),
                record(HealthRecordType.BP_DIA, today, java.time.Instant.now()),
                record(HealthRecordType.WEIGHT, today, java.time.Instant.now()),
                // HbA1c (always offered) done 2 months ago
                record(HealthRecordType.HBA1C, today.minusMonths(2), null)));

        List<TypeView> form = withRecords.formTypes();

        assertThat(recommended(form)).containsExactly("BP", "TSH");
        assertThat(form).extracting(TypeView::type)
                        .contains("EGFR", "LDL", "HBA1C", "WEIGHT")
                        .doesNotHaveDuplicates();
        assertThat(withRecords.currentCodes()).contains("EGFR", "LDL", "HBA1C");
    }

    @Test
    void resultBeforeTheReportDoesNotCountAsDone() {
        java.time.Instant sentAt = java.time.Instant.now()
                                                    .minus(java.time.Duration.ofDays(5));
        java.time.LocalDate today = java.time.LocalDate.now();
        // dated and entered before the report, interval passed: the report asked for it
        assertThat(HealthRecordTypeService.isDone("EGFR", sentAt, List.of(
                record(HealthRecordType.EGFR, today.minusMonths(13), sentAt.minus(java.time.Duration.ofDays(9)))),
                                                  today)).isFalse();
        // an old record without createdAt
        assertThat(HealthRecordTypeService.isDone("EGFR", sentAt, List.of(
                record(HealthRecordType.EGFR, today.minusMonths(13), null)), today)).isFalse();
        assertThat(HealthRecordTypeService.isDone("EGFR", sentAt, List.of(
                record(HealthRecordType.EGFR, today, null)), today)).isTrue();
        assertThat(HealthRecordTypeService.isDone("BP", null, List.of(
                record(HealthRecordType.BP_SYS, today, null)), today)).isFalse();
    }

    @Test
    void withoutAReportACheckIsRecommendedOnlyWhenItsIntervalPassed() {
        java.time.LocalDate today = java.time.LocalDate.now();
        // HbA1c interval is 6 months in the catalog
        assertThat(HealthRecordTypeService.isDone("HBA1C", null, List.of(
                record(HealthRecordType.HBA1C, today.minusMonths(5), null)), today)).isTrue();
        assertThat(HealthRecordTypeService.isDone("HBA1C", null, List.of(
                record(HealthRecordType.HBA1C, today.minusMonths(7), null)), today)).isFalse();
        // a 12-month check is not due after 8 months, and never entered is due
        assertThat(HealthRecordTypeService.isDone("EGFR", null, List.of(
                record(HealthRecordType.EGFR, today.minusMonths(8), null)), today)).isTrue();
        assertThat(HealthRecordTypeService.isDone("EGFR", null, List.of(), today)).isFalse();
        // weight weekly
        assertThat(HealthRecordTypeService.isDone("WEIGHT", null, List.of(
                record(HealthRecordType.WEIGHT, today.minusDays(3), null)), today)).isTrue();
        assertThat(HealthRecordTypeService.isDone("WEIGHT", null, List.of(
                record(HealthRecordType.WEIGHT, today.minusDays(8), null)), today)).isFalse();
    }

    @Test
    void aReportCannotAskForACheckBeforeItsInterval() {
        java.time.Instant sentAt = java.time.Instant.now()
                                                    .minus(java.time.Duration.ofDays(5));
        java.time.LocalDate today = java.time.LocalDate.now();
        // ferritin measured 2 months ago (12-month interval): not recommended even if a report asks for it
        assertThat(HealthRecordTypeService.isDone("FERRITIN", sentAt, List.of(
                record(HealthRecordType.FERRITIN, today.minusMonths(2), sentAt.minus(java.time.Duration.ofDays(30)))),
                                                  today)).isTrue();
        // weight asked for by a report, measured 3 days ago: wait for the week
        assertThat(HealthRecordTypeService.isDone("WEIGHT", sentAt, List.of(
                record(HealthRecordType.WEIGHT, today.minusDays(3), null)), today)).isTrue();
        assertThat(HealthRecordTypeService.isDone("WEIGHT", sentAt, List.of(
                record(HealthRecordType.WEIGHT, today.minusDays(8), null)), today)).isFalse();
        // a 12-month check done 13 months ago and a report ask: due
        assertThat(HealthRecordTypeService.isDone("FERRITIN", sentAt, List.of(
                record(HealthRecordType.FERRITIN, today.minusMonths(13), null)), today)).isFalse();
        assertThat(HealthRecordTypeService.isDone("FERRITIN", sentAt, List.of(
                record(HealthRecordType.FERRITIN, today, null)), today)).isTrue();
    }
}
