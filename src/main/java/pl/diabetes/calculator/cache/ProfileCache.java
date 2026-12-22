package pl.diabetes.calculator.cache;


import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.Profile;
import pl.diabetes.calculator.model.TimeValue;
import pl.diabetes.calculator.model.nightscout.response.ProfileResponse;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

@Component
@org.springframework.context.annotation.Profile("prod")
@RequestScope
public class ProfileCache {

    private final NightscoutReadClient nightscoutReadClient;

    @Getter
    private Profile profile;

    ProfileCache(NightscoutReadClient nightscoutReadClient) {
        this.nightscoutReadClient = nightscoutReadClient;
        profile = getCurrentProfileFromNightscout();
    }

    private Profile getCurrentProfileFromNightscout() {
        List<ProfileResponse> profileResponses = nightscoutReadClient.getProfiles();
        Optional<ProfileResponse> latestProfileResponseOpt = profileResponses.stream()
                                                                             .reduce((d1, d2) -> d1.getDate()
                                                                                                   .after(d2.getDate()) ? d1 : d2);
        if (latestProfileResponseOpt.isEmpty()) {
            throw new RuntimeException("ERROR: No profiles found in nightscout");
        }
        ProfileResponse latestProfileResponse = latestProfileResponseOpt.get();
        String currentProfile = latestProfileResponse.getDefaultProfile();
        JsonNode profile = latestProfileResponse.getStore()
                                                .get(currentProfile);

        Profile responseProfile = new Profile();
        // AAPS leaves "dia" out of the profile when the insulin carries its own DIA (e.g. Fiasp)
        JsonNode dia = profile.get("dia");
        responseProfile.setDia(dia == null || dia.isNull() ? null : dia.asDouble());
        responseProfile.setInsulinCarbRatio(getTimeValues(profile, "carbratio"));
        responseProfile.setInsulinSensitivityRatio(profile.withArray("sens")
                                                          .get(0)
                                                          .get("value")
                                                          .asDouble());
        responseProfile.setUpperTarget(profile.withArray("target_high")
                                              .get(0)
                                              .get("value")
                                              .asInt());
        responseProfile.setLowerTarget(profile.withArray("target_low")
                                              .get(0)
                                              .get("value")
                                              .asInt());
        responseProfile.setBasal(getTimeValues(profile, "basal"));
        return responseProfile;
    }

    private List<TimeValue> getTimeValues(JsonNode profile, String propertyName) {
        Iterator<JsonNode> profileSegments = profile.withArray(propertyName)
                                                    .elements();
        List<TimeValue> timeValues = new ArrayList<>();
        while (profileSegments.hasNext()) {
            JsonNode profileSegment = profileSegments.next();
            timeValues.add(new TimeValue(profileSegment.get("time")
                                                       .asText(),
                                         profileSegment.get("value")
                                                       .asDouble()));
        }
        return timeValues;
    }
}
