package pl.diabetes.calculator.report.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class LoopStateTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private LoopState parse(String json) throws Exception {
        return LoopState.parse(mapper.readTree(json));
    }

    @Test
    void dynamicIsfWinsOverTheReasonText() throws Exception {
        LoopState s = parse("""
                {"date": 1, "openaps": {"suggested": {"timestamp": "2026-12-01T10:00:00Z", "sensitivityRatio": 1.12,
                 "variable_sens": 41.3, "targetBG": 100,
                 "reason": "Autosens ratio: 1.12, ISF: 50→45, CR: 9.5, Target: 100"}}}
                """);

        assertThat(s.time()).isEqualTo(Instant.parse("2026-12-01T10:00:00Z")
                                              .toEpochMilli());
        assertThat(s.sensitivityRatio()).isEqualTo(1.12);
        assertThat(s.variableSens()).isEqualTo(41.3);
        assertThat(s.isf()).isEqualTo(41.3);
        assertThat(s.carbRatio()).isEqualTo(9.5);
        assertThat(s.targetBg()).isEqualTo(100.0);
    }

    @Test
    void isfFromReasonTakesTheAdjustedValue() throws Exception {
        LoopState arrow = parse("""
                {"date": 5, "openaps": {"suggested": {"sensitivityRatio": 0.9, "reason": "COB: 0, ISF: 50→55, CR: 10"}}}
                """);
        LoopState plain = parse("""
                {"date": 5, "openaps": {"suggested": {"reason": "COB: 0, Dev: 5, ISF: 48, CR: 10"}}}
                """);

        assertThat(arrow.time()).isEqualTo(5);
        assertThat(arrow.isf()).isEqualTo(55.0);
        assertThat(arrow.variableSens()).isNull();
        assertThat(plain.isf()).isEqualTo(48.0);
        assertThat(plain.sensitivityRatio()).isNull();
    }

    @Test
    void documentsWithoutLoopResultAreSkipped() throws Exception {
        assertThat(parse("{\"date\": 5, \"pump\": {\"reservoir\": 40}}")).isNull();
        assertThat(parse("{\"date\": 5, \"openaps\": {\"suggested\": {\"reason\": \"no data\"}}}")).isNull();
        assertThat(parse("{\"openaps\": {\"suggested\": {\"sensitivityRatio\": 1.0}}}")).isNull();
    }

    @Test
    void readsInsulinCarbsDeviationAndStatusAsAapsSendsThem() throws Exception {
        LoopState s = parse("""
                {"date": 1, "pump": {"status": {"status": "Zamknięta pętla"}},
                 "openaps": {"iob": {"iob": -0.791, "basaliob": -2.365, "activity": 0.0013},
                  "suggested": {"timestamp": "2026-12-08T17:39:39.450Z", "sensitivityRatio": 0.96,
                   "variable_sens": 25.7, "COB": 35.06, "IOB": -0.7, "eventualBG": 257, "insulinReq": 0,
                   "reason": "Dosing sensitivity: 25.7 using current BG;COB: 35,1, Dev: -5, BGI: -0,3, ISF: 26, CR: 5,6, Target: 160"}}}
                """);

        assertThat(s.iob()).isEqualTo(-0.791);
        assertThat(s.basalIob()).isEqualTo(-2.365);
        assertThat(s.activityPerHour()).isCloseTo(0.078, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(s.cob()).isEqualTo(35.06);
        assertThat(s.deviation()).isEqualTo(-5.0);
        assertThat(s.bgi()).isEqualTo(-0.3);
        assertThat(s.eventualBg()).isEqualTo(257.0);
        assertThat(s.insulinReq()).isEqualTo(0.0);
        assertThat(s.carbRatio()).isEqualTo(5.6);
        assertThat(s.pumpStatus()).isEqualTo(LoopState.CLOSED_LOOP);
        assertThat(s.isLoopRun()).isTrue();
        assertThat(s.fasting()).isFalse(); // carbs on board
    }

    @Test
    void decimalCommaDeviationAndIobFromSuggestedWhenIobBlockMissing() throws Exception {
        LoopState s = parse("""
                {"date": 7, "openaps": {"suggested": {"IOB": 1.2, "COB": 0, "reason": "COB: 0, Dev: 0,5, BGI: -1"}}}
                """);

        assertThat(s.iob()).isEqualTo(1.2);
        assertThat(s.deviation()).isEqualTo(0.5);
        assertThat(s.bgi()).isEqualTo(-1.0);
        assertThat(s.fasting()).isFalse(); // no basal IOB, cannot tell
    }

    @Test
    void statusOnlyDocumentIsKeptButIsNotALoopRun() throws Exception {
        LoopState s = parse("{\"date\": 9, \"pump\": {\"status\": {\"status\": \"Pętla wstrzymana\"}}}");

        assertThat(s.time()).isEqualTo(9);
        assertThat(s.pumpStatus()).isEqualTo("Pętla wstrzymana");
        assertThat(s.isLoopRun()).isFalse();
    }

    @Test
    void fastingNeedsNoCarbsAndLittleBolusInsulin() {
        assertThat(state(0.3, 0.1, 0.0).fasting()).isTrue();
        assertThat(state(-0.5, -0.6, null).fasting()).isTrue();
        assertThat(state(1.5, 0.1, 0.0).fasting()).isFalse();
        assertThat(state(0.3, 0.1, 5.0).fasting()).isFalse();
    }

    @Test
    void theSameRunUploadedTwiceCountsOnceKeepingTheLaterUpload() {
        LoopState suggested = new LoopState(10, 1.0, null, null, null, null);
        LoopState enacted = new LoopState(10, 1.1, null, null, null, null);
        LoopState other = new LoopState(5, 0.9, null, null, null, null);

        assertThat(LoopState.distinctByTime(java.util.List.of(suggested, enacted, other))).containsExactly(other,
                                                                                                         enacted);
    }

    private static LoopState state(double iob, double basalIob, Double cob) {
        return new LoopState(1, 1.0, null, null, null, null, iob, basalIob, null, cob, null, null, null, null, null);
    }
}
