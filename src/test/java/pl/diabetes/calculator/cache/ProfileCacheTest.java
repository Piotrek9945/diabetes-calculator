package pl.diabetes.calculator.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.nightscout.response.ProfileResponse;

import java.sql.Timestamp;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProfileCacheTest {

    /** AAPS with a per-insulin DIA (e.g. Fiasp) uploads the profile store without "dia". */
    @Test
    void profileWithoutDiaLoads() throws Exception {
        ProfileResponse response = new ProfileResponse();
        response.setDefaultProfile("dostrojony");
        response.setDate(new Timestamp(1796578503976L));
        response.setStore(new ObjectMapper().readTree("""
                {"dostrojony": {
                  "carbratio": [{"time": "00:00", "value": 5.6}],
                  "sens": [{"time": "00:00", "value": 22}],
                  "basal": [{"time": "00:00", "value": 1.46}],
                  "target_low": [{"time": "00:00", "value": 90}],
                  "target_high": [{"time": "00:00", "value": 100}],
                  "units": "mg/dl", "timezone": "Europe/Warsaw"}}
                """));
        NightscoutReadClient client = mock(NightscoutReadClient.class);
        when(client.getProfiles()).thenReturn(List.of(response));

        ProfileCache cache = new ProfileCache(client);

        assertThat(cache.getProfile().getDia()).isNull();
        assertThat(cache.getProfile().getCurrentInsulinCarbRatio()).isEqualTo(5.6);
    }
}
