package pl.diabetes.calculator.report.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProfileTimelineTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
    // basal 1.0 until 06:00, then 0.5; no dia, insulin in iCfg (7 h, peak 55 min)
    private static final String PROFILE_JSON = """
            {"units":"mg/dl","basal":[{"time":"00:00","value":1.0},{"time":"06:00","value":0.5}],
             "carbratio":[{"time":"00:00","value":10}],"sens":[{"time":"00:00","value":50}],
             "target_low":[{"time":"00:00","value":100}],"target_high":[{"time":"00:00","value":110}],
             "iCfg":{"insulinLabel":"Fiasp","insulinEndTime":25200000,"insulinPeakTime":3300000,"concentration":1.0}}
            """;

    private static Treatment profileSwitch(int percentage, int timeshift) throws Exception {
        Treatment t = new Treatment();
        t.setEventType("Profile Switch");
        t.setDate(DAY.atStartOfDay(ZONE)
                     .minusDays(1)
                     .toInstant()
                     .toEpochMilli());
        t.setProfile("dostrojony");
        t.setPercentage(percentage);
        t.setTimeshift(timeshift);
        t.setProfileJson(PROFILE_JSON);
        t.setIcfg(new ObjectMapper().readTree(
                "{\"insulinLabel\":\"Fiasp 55m 7h U100\",\"insulinEndTime\":25200000,"
                        + "\"insulinPeakTime\":3300000,\"concentration\":1}"));
        return t;
    }

    @Test
    void switchCarriesTheWholeDayProfileAndInsulinWithoutAProfileStore() throws Exception {
        ProfileTimeline timeline = new ProfileTimeline(Map.of(), "dostrojony", List.of(profileSwitch(100, 0)), ZONE);

        List<ProfileTimeline.HourValues> day = timeline.day(DAY);

        assertThat(timeline.hasProfile()).isTrue();
        assertThat(day).hasSize(24);
        assertThat(day.get(5)
                      .basal()).isEqualTo(1.0);
        assertThat(day.get(6)
                      .basal()).isEqualTo(0.5);
        assertThat(day.get(12)
                      .targetHigh()).isEqualTo(110.0);
        long noon = DAY.atTime(12, 0)
                       .atZone(ZONE)
                       .toInstant()
                       .toEpochMilli();
        InsulinConfig insulin = timeline.insulinAt(noon);
        assertThat(insulin.label()).isEqualTo("Fiasp 55m 7h U100");
        assertThat(insulin.diaHours()).isEqualTo(7.0);
        assertThat(insulin.peakMinutes()).isEqualTo(55);
        assertThat(insulin.concentrationLabel()).isEqualTo("U100");
        assertThat(timeline.diaAt(noon)).isEqualTo(7.0);
    }

    @Test
    void percentageScalesAndTimeshiftMovesTheProfile() throws Exception {
        ProfileTimeline timeline = new ProfileTimeline(Map.of(), "dostrojony", List.of(profileSwitch(120, 2)), ZONE);

        List<ProfileTimeline.HourValues> day = timeline.day(DAY);

        // value at t = profile at t − 2 h: the 06:00 change shows at 08:00
        assertThat(day.get(7)
                      .basal()).isEqualTo(1.2);
        assertThat(day.get(8)
                      .basal()).isEqualTo(0.6);
        assertThat(day.get(8)
                      .carbRatio()).isEqualTo(8.3);
        assertThat(day.get(8)
                      .sensitivity()).isEqualTo(41.7);
    }

    @Test
    void profileJsonWithoutDiaTakesItFromInsulinConfig() {
        TherapyProfile p = TherapyProfile.fromProfileJson("x", PROFILE_JSON);

        assertThat(p.dia()).isEqualTo(7.0);
        assertThat(TherapyProfile.fromProfileJson("x", "nie json")).isNull();
        assertThat(TherapyProfile.fromProfileJson("x", null)).isNull();
    }
}
