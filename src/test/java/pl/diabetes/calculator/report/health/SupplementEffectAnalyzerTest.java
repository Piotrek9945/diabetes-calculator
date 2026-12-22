package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.Supplement;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SupplementEffectAnalyzerTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 7);

    static Supplement supplement(String name, double dose, String unit, LocalDate since, LocalDate until) {
        Supplement s = new Supplement();
        s.setKind(Supplement.SUPPLEMENT);
        s.setName(name);
        s.setDose(dose);
        s.setUnit(unit);
        s.setSince(since);
        s.setUntil(until);
        s.setActive(until == null);
        return s;
    }

    static HealthRecord lab(HealthRecordType type, double value, LocalDate date) {
        HealthRecord r = new HealthRecord();
        r.setType(type);
        r.setValue(value);
        r.setUnit(type.getDefaultUnit());
        r.setDate(date);
        return r;
    }

    @Test
    void vitaminDRiseAfterFourMonthsIsAnImprovement() {
        var s = supplement("Witamina D3", 2000, "IU", LocalDate.of(2026, 8, 1), null);
        var records = List.of(lab(HealthRecordType.VITAMIN_D, 20, LocalDate.of(2026, 7, 20)),
                              lab(HealthRecordType.VITAMIN_D, 35, LocalDate.of(2026, 12, 1)));

        var e = SupplementEffectAnalyzer.analyze(List.of(s), records, TODAY);

        assertThat(e).singleElement()
                     .satisfies(x -> {
                         assertThat(x.nutrient()).isEqualTo("witamina D");
                         assertThat(x.monthsTaken()).isEqualTo(4);
                         assertThat(x.labBefore()
                                     .value()).isEqualTo(20.0);
                         assertThat(x.changePct()).isEqualTo(75);
                         assertThat(x.verdict()).isEqualTo(SupplementEffectAnalyzer.BETTER);
                     });
    }

    @Test
    void noLabSinceTheStartAndTooEarly() {
        var old = supplement("Witamina D3", 2000, "IU", LocalDate.of(2026, 6, 1), null);
        var fresh = supplement("Magnez", 200, "mg", LocalDate.of(2026, 11, 20), null);

        var e = SupplementEffectAnalyzer.analyze(List.of(old, fresh), List.of(), TODAY);

        assertThat(e).extracting(SupplementEffectAnalyzer.Effect::nutrient, SupplementEffectAnalyzer.Effect::verdict)
                     .containsExactly(org.assertj.core.groups.Tuple.tuple("witamina D",
                                                                          SupplementEffectAnalyzer.NO_CHECK),
                                      org.assertj.core.groups.Tuple.tuple("magnez",
                                                                          SupplementEffectAnalyzer.TOO_EARLY));
    }

    @Test
    void doseChangePeriodsAddUpToOneNutrient() {
        var first = supplement("Vigantoletten 1000", 1000, "IU", LocalDate.of(2025, 12, 1), LocalDate.of(2026, 5, 31));
        var second = supplement("Witamina D3 2000", 2000, "IU", LocalDate.of(2026, 6, 1), null);

        var e = SupplementEffectAnalyzer.analyze(List.of(second, first), List.of(), TODAY);

        assertThat(e).singleElement()
                     .satisfies(x -> {
                         assertThat(x.since()).isEqualTo("2025-12-01");
                         assertThat(x.active()).isTrue();
                         assertThat(x.monthsTaken()).isEqualTo(5 + 6);
                         assertThat(x.doses()).containsExactly("1000 IU, 2025-12-01 – 2026-05-31",
                                                               "2000 IU, 2026-06-01 – teraz");
                     });
    }

    @Test
    void medicationsAreNotJudged() {
        var drug = supplement("Ramipril", 5, "mg", LocalDate.of(2025, 1, 1), null);
        drug.setKind(Supplement.MEDICATION);

        assertThat(SupplementEffectAnalyzer.analyze(List.of(drug), List.of(), TODAY)).isEmpty();
    }
}
