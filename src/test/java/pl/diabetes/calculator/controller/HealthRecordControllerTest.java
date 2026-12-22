package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.report.HealthRecordTypeService;
import pl.diabetes.calculator.repository.HealthRecordRepository;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class HealthRecordControllerTest {

    private final HealthRecordRepository repository = mock(HealthRecordRepository.class);
    private final HealthRecordController controller = new HealthRecordController(repository,
                                                                                 mock(HealthRecordTypeService.class));

    private static HealthRecordController.HealthRecordRequest custom(String name, Double value, String text) {
        return new HealthRecordController.HealthRecordRequest("CUSTOM", value, "", LocalDate.of(2026, 12, 1), null,
                                                              name, text);
    }

    @Test
    void bloodPressureGetsTheCurrentPartOfDayAndOtherResultsDoNot() {
        saveOk("BP_SYS", 128.0, null);
        saveOk("BP_DIA", 82.0, null);
        saveOk("HBA1C", 6.5, null);

        ArgumentCaptor<HealthRecord> saved = ArgumentCaptor.forClass(HealthRecord.class);
        verify(repository, org.mockito.Mockito.times(3)).save(saved.capture());
        assertThat(saved.getAllValues()
                        .get(0)
                        .getPartOfDay()).isIn("rano", "dzień", "wieczór", "noc");
        assertThat(saved.getAllValues()
                        .get(1)
                        .getPartOfDay()).isNotNull();
        assertThat(saved.getAllValues()
                        .get(2)
                        .getPartOfDay()).isNull();
    }

    @Test
    void customTestNeedsANameAndAResult() {
        assertThat(controller.add(custom(" ", null, "słomkowy"))
                             .getStatusCode()
                             .value()).isEqualTo(400);
        assertThat(controller.add(custom("kolor moczu", null, " "))
                             .getStatusCode()
                             .value()).isEqualTo(400);
        assertThat(controller.add(custom("x".repeat(81), 1.0, null))
                             .getStatusCode()
                             .value()).isEqualTo(400);
    }

    @Test
    void customTestNamedLikeACatalogTestIsSavedAsThatType() {
        var response = controller.add(new HealthRecordController.HealthRecordRequest("CUSTOM", 82.0, "fl",
                                                                                     LocalDate.of(2026, 12, 1), null,
                                                                                     " MCV ", null));

        ArgumentCaptor<HealthRecord> saved = ArgumentCaptor.forClass(HealthRecord.class);
        verify(repository).save(saved.capture());
        assertThat(response.getStatusCode()
                           .value()).isEqualTo(201);
        assertThat(saved.getValue()
                        .getType()).isEqualTo(HealthRecordType.MCV);
        assertThat(saved.getValue()
                        .getName()).isNull();
    }

    @Test
    void customNamesAreMatchedToTheCatalogOnlyWhenTheyAreOne() {
        assertThat(HealthRecordType.fromCustomName("Hemoglobina")).contains(HealthRecordType.HEMOGLOBIN);
        assertThat(HealthRecordType.fromCustomName("HGB")).contains(HealthRecordType.HEMOGLOBIN);
        assertThat(HealthRecordType.fromCustomName("Płytki krwi")).contains(HealthRecordType.PLATELETS);
        assertThat(HealthRecordType.fromCustomName("MCH")).isEmpty();
        assertThat(HealthRecordType.fromCustomName("kolor moczu")).isEmpty();
        assertThat(HealthRecordType.fromCustomName("BP_SYS")).isEmpty();
    }

    @Test
    void customTestWithTextIsSavedWithItsName() {
        var response = controller.add(custom(" kolor moczu ", null, " słomkowy "));

        ArgumentCaptor<HealthRecord> saved = ArgumentCaptor.forClass(HealthRecord.class);
        verify(repository).save(saved.capture());
        assertThat(response.getStatusCode()
                           .value()).isEqualTo(201);
        assertThat(response.getBody()).isEqualTo("Zapisano: kolor moczu");
        assertThat(saved.getValue()
                        .getType()).isEqualTo(HealthRecordType.CUSTOM);
        assertThat(saved.getValue()
                        .getName()).isEqualTo("kolor moczu");
        assertThat(saved.getValue()
                        .getTextValue()).isEqualTo("słomkowy");
        assertThat(HealthRecordController.HealthRecordResponse.of(saved.getValue())
                                                              .label()).isEqualTo("kolor moczu");
    }

    @Test
    void catalogTypesAreCheckedForRangeAndRejectText() {
        var tooLow = new HealthRecordController.HealthRecordRequest("MAGNESIUM", 0.3, null, null, null);
        var text = new HealthRecordController.HealthRecordRequest("HBA1C", 6.5, null, null, null, null, "dobry");

        assertThat(controller.add(tooLow)
                             .getBody()).contains("poza zakresem 0.5–7 mg/dl");
        assertThat(controller.add(text)
                             .getStatusCode()
                             .value()).isEqualTo(400);
    }

    private HealthRecord saveOk(String type, Double value, String unit) {
        var response = controller.add(new HealthRecordController.HealthRecordRequest(type, value, unit, null, null));
        assertThat(response.getStatusCode()
                           .value()).as(response.getBody())
                                    .isEqualTo(201);
        ArgumentCaptor<HealthRecord> saved = ArgumentCaptor.forClass(HealthRecord.class);
        verify(repository, atLeastOnce()).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void alternativeUnitIsConvertedToTheStoredOne() {
        HealthRecord mg = saveOk("MAGNESIUM", 0.9, "mmol/l");
        assertThat(mg.getValue()).isEqualTo(2.19);
        assertThat(mg.getUnit()).isEqualTo("mg/dl");

        HealthRecord b12 = saveOk("VITAMIN_B12", 400.0, "pmol/l");
        assertThat(b12.getValue()).isEqualTo(542.01);
        assertThat(b12.getUnit()).isEqualTo("pg/ml");
    }

    @Test
    void storedUnitOrNoneKeepsTheValue() {
        HealthRecord mg = saveOk("MAGNESIUM", 2.06, null);
        assertThat(mg.getValue()).isEqualTo(2.06);
        assertThat(mg.getUnit()).isEqualTo("mg/dl");
    }

    @Test
    void rangeIsCheckedAfterConversion() {
        var response = controller.add(new HealthRecordController.HealthRecordRequest("MAGNESIUM", 5.0, "mmol/l", null,
                                                                                     null));
        assertThat(response.getStatusCode()
                           .value()).isEqualTo(400);
        assertThat(response.getBody()).contains("poza zakresem 0.5–7 mg/dl");
    }

    @Test
    void unknownUnitIsRejected() {
        var response = controller.add(new HealthRecordController.HealthRecordRequest("MAGNESIUM", 2.0, "mEq/l", null,
                                                                                     null));
        assertThat(response.getStatusCode()
                           .value()).isEqualTo(400);
        assertThat(response.getBody()).isEqualTo("Nieznana jednostka „mEq/l” dla magnez. Dozwolone: mg/dl, mmol/l");
    }

    @Test
    void examWithoutValueIgnoresTheUnit() {
        saveOk("EYE_EXAM", null, "cm");
    }

    @Test
    void customTestKeepsItsFreeUnit() {
        controller.add(new HealthRecordController.HealthRecordRequest("CUSTOM", 2.52, "mmol/l", null, null,
                                                                      "Wapń całkowity", null));
        ArgumentCaptor<HealthRecord> saved = ArgumentCaptor.forClass(HealthRecord.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue()
                        .getUnit()).isEqualTo("mmol/l");
        assertThat(saved.getValue()
                        .getValue()).isEqualTo(2.52);
    }

    private static HealthRecordController.HealthRecordRequest bound(String qualifier, Double value) {
        return new HealthRecordController.HealthRecordRequest("EGFR", value, null, LocalDate.of(2026, 12, 1), null,
                                                              null, null, qualifier);
    }

    @Test
    void boundResultKeepsItsQualifier() {
        var response = controller.add(bound(" > ", 90.0));

        ArgumentCaptor<HealthRecord> saved = ArgumentCaptor.forClass(HealthRecord.class);
        verify(repository).save(saved.capture());
        assertThat(response.getStatusCode()
                           .value()).isEqualTo(201);
        assertThat(saved.getValue()
                        .getValue()).isEqualTo(90.0);
        assertThat(saved.getValue()
                        .getQualifier()).isEqualTo(">");
        assertThat(saved.getValue()
                        .getCreatedAt()).isNotNull();
        assertThat(saved.getValue()
                        .valueText()).isEqualTo(">90");
        assertThat(HealthRecordController.HealthRecordResponse.of(saved.getValue())
                                                              .qualifier()).isEqualTo(">");
    }

    @Test
    void unknownQualifierOrQualifierWithoutValueIsRejected() {
        assertThat(controller.add(bound(">=", 90.0))
                             .getStatusCode()
                             .value()).isEqualTo(400);
        assertThat(controller.add(new HealthRecordController.HealthRecordRequest(
                "EYE_EXAM", null, null, LocalDate.of(2026, 12, 1), null, null, null, "<"))
                             .getStatusCode()
                             .value()).isEqualTo(400);
    }
}
