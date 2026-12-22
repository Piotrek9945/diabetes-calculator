package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.repository.WearableDailyRepository;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WearableDailyControllerTest {

    private final WearableDailyRepository repository = mock(WearableDailyRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new WearableDailyController(repository, org.mockito.Mockito.mock(pl.diabetes.calculator.service.HomeAssistantWearableSync.class)))
                                               .build();

    @Test
    void mergesIntoTheStoredDayAndDropsImplausibleValues() throws Exception {
        WearableDaily stored = new WearableDaily();
        stored.setDate(LocalDate.of(2026, 12, 5));
        stored.setWeightKg(82.0);
        stored.setSteps(100);
        when(repository.findById(LocalDate.of(2026, 12, 5))).thenReturn(Optional.of(stored));

        mvc.perform(post("/wearable-daily").contentType(MediaType.APPLICATION_JSON)
                                           .content("""
                                                   [{"date":"2026-12-05","steps":8123,"sleepMinutes":410,
                                                     "restingHeartRate":58,"bpSystolic":400,"bpDiastolic":82,
                                                     "weightKg":null,"sleepStart":"23:40","sleepEnd":"06:55",
                                                     "deepSleepMinutes":95,"remSleepMinutes":88,"spo2Avg":95.4,
                                                     "spo2Min":101,"distanceKm":6.2,"sleepScore":81,
                                                     "energyScore":120,"caloriesTotal":2100,"activeCalories":250,
                                                     "activeMinutes":54,"floors":12}]
                                                   """))
           .andExpect(status().isOk())
           .andExpect(content().string("Zapisano dni: 1, odrzucono: 3"));

        ArgumentCaptor<WearableDaily> saved = ArgumentCaptor.forClass(WearableDaily.class);
        verify(repository).save(saved.capture());
        WearableDaily w = saved.getValue();
        assertThat(w.getSteps()).isEqualTo(8123);
        assertThat(w.getSleepMinutes()).isEqualTo(410);
        assertThat(w.getRestingHeartRate()).isEqualTo(58);
        assertThat(w.getBpSystolic()).isNull();
        assertThat(w.getBpDiastolic()).isEqualTo(82);
        assertThat(w.getWeightKg()).isEqualTo(82.0); // null keeps the stored value
        assertThat(w.getSleepStart()).isEqualTo(java.time.LocalTime.of(23, 40));
        assertThat(w.getSleepEnd()).isEqualTo(java.time.LocalTime.of(6, 55));
        assertThat(w.getDeepSleepMinutes()).isEqualTo(95);
        assertThat(w.getRemSleepMinutes()).isEqualTo(88);
        assertThat(w.getSpo2Avg()).isEqualTo(95.4);
        assertThat(w.getSpo2Min()).isNull(); // 101% is impossible
        assertThat(w.getDistanceKm()).isEqualTo(6.2);
        assertThat(w.getSleepScore()).isEqualTo(81);
        assertThat(w.getEnergyScore()).isNull(); // above 100
        assertThat(w.getCaloriesTotal()).isEqualTo(2100);
        assertThat(w.getActiveCalories()).isEqualTo(250);
        assertThat(w.getActiveMinutes()).isEqualTo(54);
        assertThat(w.getFloors()).isEqualTo(12);
        assertThat(w.getUpdatedAt()).isNotNull();
        assertThat(w.getPhoneSyncedAt()).isNotNull();
    }

    @Test
    void storesValidHoursSortedAndDropsBadOnes() throws Exception {
        when(repository.findById(any())).thenReturn(Optional.empty());

        mvc.perform(post("/wearable-daily").contentType(MediaType.APPLICATION_JSON)
                                           .content("""
                                                   [{"date":"2026-12-05","steps":900,"hours":[
                                                     {"hour":9,"steps":500,"hrAvg":72,"hrMin":60,"hrMax":300,"activeMinutes":12},
                                                     {"hour":8,"steps":400,"hrAvg":70,"activeMinutes":75},
                                                     {"hour":24,"steps":10},
                                                     {"hour":3}]}]
                                                   """))
           .andExpect(status().isOk())
           .andExpect(content().string("Zapisano dni: 1, odrzucono: 3"));

        ArgumentCaptor<WearableDaily> saved = ArgumentCaptor.forClass(WearableDaily.class);
        verify(repository).save(saved.capture());
        assertThat(pl.diabetes.calculator.model.WearableHour.parse(saved.getValue()
                                                                        .getHours())).containsExactly(
                new pl.diabetes.calculator.model.WearableHour(8, 400, 70, null, null), // 75 active min dropped
                new pl.diabetes.calculator.model.WearableHour(9, 500, 72, 60, null, 12));
    }

    @Test
    void emptyBodyIsRejected() throws Exception {
        mvc.perform(post("/wearable-daily").contentType(MediaType.APPLICATION_JSON)
                                           .content("[]"))
           .andExpect(status().isBadRequest());

        verify(repository, never()).save(any());
    }

    @Test
    void statusIsServedFromTheStoredDays() throws Exception {
        when(repository.findAllByDateBetweenOrderByDateAsc(any(), any())).thenReturn(java.util.List.of());

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/wearable-daily/status"))
           .andExpect(status().isOk());
    }
}
