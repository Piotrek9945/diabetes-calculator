package pl.diabetes.calculator.model.entity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.diabetes.calculator.model.entity.HealthRecordType.*;

class HealthRecordUnitsTest {

    @Test
    void storedUnitFirstThenAlternatives() {
        assertThat(HealthRecordUnits.units(MAGNESIUM)).containsExactly("mg/dl", "mmol/l");
        assertThat(HealthRecordUnits.units(HEMOGLOBIN)).containsExactly("g/dl", "mmol/l", "g/l");
        assertThat(HealthRecordUnits.units(ALT)).containsExactly("U/l");
        assertThat(HealthRecordUnits.units(EYE_EXAM)).isEmpty();
        assertThat(HealthRecordUnits.units(CUSTOM)).isEmpty();
    }

    @Test
    void convertsToStoredUnit() {
        assertThat(HealthRecordUnits.toStored(MAGNESIUM, 0.9, "mmol/l")).contains(2.19);
        assertThat(HealthRecordUnits.toStored(LDL, 3.0, "mmol/l")).contains(116.01);
        assertThat(HealthRecordUnits.toStored(TG, 1.0, "mmol/l")).contains(88.57);
        assertThat(HealthRecordUnits.toStored(HBA1C, 53.0, "mmol/mol")).contains(7.0);
        assertThat(HealthRecordUnits.toStored(VITAMIN_D, 75.0, "nmol/l")).contains(30.05);
        assertThat(HealthRecordUnits.toStored(VITAMIN_B12, 400.0, "pmol/l")).contains(542.01);
        assertThat(HealthRecordUnits.toStored(HEMOGLOBIN, 150.0, "g/l")).contains(15.0);
        assertThat(HealthRecordUnits.toStored(TSH, 2.5, "µIU/ml")).contains(2.5);
    }

    @Test
    void storedOrBlankUnitKeepsValue() {
        assertThat(HealthRecordUnits.toStored(MAGNESIUM, 2.064, "mg/dl")).contains(2.064);
        assertThat(HealthRecordUnits.toStored(MAGNESIUM, 2.064, null)).contains(2.064);
        assertThat(HealthRecordUnits.toStored(MAGNESIUM, 2.064, " ")).contains(2.064);
    }

    @Test
    void matchesUnitLoosely() {
        assertThat(HealthRecordUnits.toStored(MAGNESIUM, 1.0, "MMOL/L")).contains(2.43);
        assertThat(HealthRecordUnits.toStored(MAGNESIUM, 1.0, " mmol / l ")).contains(2.43);
        assertThat(HealthRecordUnits.toStored(CREATININE, 88.4, "umol/l")).contains(1.0);
        assertThat(HealthRecordUnits.toStored(CREATININE, 88.4, "\u03bcmol/l")).contains(1.0);
    }

    @Test
    void sameUnitUnderAnotherNameIsNotRounded() {
        assertThat(HealthRecordUnits.toStored(TSH, 0.004, "µIU/ml")).contains(0.004);
        assertThat(HealthRecordUnits.toStored(TSH, 0.012, "µIU/ml")).contains(0.012);
    }

    @Test
    void rejectsUnknownUnit() {
        assertThat(HealthRecordUnits.toStored(MAGNESIUM, 1.0, "mEq/l")).isEmpty();
        assertThat(HealthRecordUnits.toStored(ALT, 30.0, "µkat/l")).isEmpty();
    }

    @Test
    void everyValueTypeHasItsStoredUnitFirst() {
        for (HealthRecordType t : HealthRecordType.catalog()) {
            if (t.isValueRequired()) {
                assertThat(HealthRecordUnits.units(t)).first()
                                                      .isEqualTo(t.getDefaultUnit());
            }
        }
    }

    @Test
    void catalogRangesFitRealResults() {
        assertThat(TSH.getMin()).isEqualTo(0.001);
        assertThat(MAGNESIUM.getMin()).isEqualTo(0.5);
        assertThat(VITAMIN_B12.getDescription()).doesNotContain("podziel");
        assertThat(MAGNESIUM.getDescription()).doesNotContain("pomnóż");
    }
}
