package pl.diabetes.calculator.cache;


import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import pl.diabetes.calculator.model.Profile;
import pl.diabetes.calculator.model.TimeValue;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.Mockito.when;

@TestConfiguration
public class MockedProfileCacheConfig {

    public final static double INSULIN_CARB_RATIO = 5.2;

    @Bean
    ProfileCache getProfile() {
        ProfileCache profileCache = Mockito.mock(ProfileCache.class);
        Profile profile = new Profile();
        List<TimeValue> insulinCarbRatioTimeValues = new ArrayList<>();
        insulinCarbRatioTimeValues.add(new TimeValue("00:00", INSULIN_CARB_RATIO));
        profile.setInsulinCarbRatio(insulinCarbRatioTimeValues);
        when(profileCache.getProfile()).thenReturn(profile);
        return profileCache;
    }
}
