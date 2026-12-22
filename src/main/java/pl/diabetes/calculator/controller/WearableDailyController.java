package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.model.WearableHour;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.service.WearableStatus;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.service.HomeAssistantWearableSync;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Daily watch data from the phone app (Health Connect, and from Samsung Health: hourly steps and active minutes,
 * sleep and energy scores, calories, active time, floors), for the reports. The app sends the last days on every
 * sync; a day is merged into its row: a value replaces the stored one, null keeps it. Values outside a plausible range
 * are dropped (stored as null). {@code hours} (steps and heart rate per local clock hour) replaces the stored hours
 * when sent and not empty.
 */
@RestController
@RequestMapping("/wearable-daily")
@RequiredArgsConstructor
@Slf4j
public class WearableDailyController {

    private final WearableDailyRepository repository;
    private final HomeAssistantWearableSync homeAssistantSync;

    public record WearableDay(LocalDate date, Integer steps, Integer exerciseMinutes, Integer sleepMinutes,
                              Integer restingHeartRate, Integer avgHeartRate, Integer bpSystolic, Integer bpDiastolic,
                              Double weightKg, Double bodyFatPct, LocalTime sleepStart, LocalTime sleepEnd,
                              Integer deepSleepMinutes, Integer remSleepMinutes, Integer lightSleepMinutes,
                              Integer awakeMinutes, Double spo2Avg, Double spo2Min, Double distanceKm,
                              List<WearableHour> hours, Integer sleepScore, Integer energyScore,
                              Integer caloriesTotal, Integer activeCalories, Integer activeMinutes, Integer floors) {
    }

    @PostMapping
    public ResponseEntity<String> save(@RequestBody List<WearableDay> days) {
        if (days == null || days.isEmpty()) {
            return ResponseEntity.badRequest()
                                 .body("Brak dni");
        }
        LocalDate tomorrow = LocalDate.now()
                                      .plusDays(1);
        int saved = 0;
        int dropped = 0;
        for (WearableDay d : days) {
            if (d == null || d.date() == null || d.date()
                                                  .isAfter(tomorrow)) {
                dropped++;
                continue;
            }
            WearableDaily row = repository.findById(d.date())
                                          .orElseGet(() -> {
                                              WearableDaily r = new WearableDaily();
                                              r.setDate(d.date());
                                              return r;
                                          });
            dropped += merge(d.steps(), 0, 100_000, row::setSteps);
            dropped += merge(d.exerciseMinutes(), 0, 1_440, row::setExerciseMinutes);
            dropped += merge(d.sleepMinutes(), 0, 1_440, row::setSleepMinutes);
            dropped += merge(d.restingHeartRate(), 25, 200, row::setRestingHeartRate);
            dropped += merge(d.avgHeartRate(), 25, 220, row::setAvgHeartRate);
            dropped += merge(d.bpSystolic(), 60, 260, row::setBpSystolic);
            dropped += merge(d.bpDiastolic(), 30, 160, row::setBpDiastolic);
            dropped += merge(d.weightKg(), 20.0, 300.0, row::setWeightKg);
            dropped += merge(d.bodyFatPct(), 2.0, 75.0, row::setBodyFatPct);
            if (d.sleepStart() != null && d.sleepEnd() != null) {
                row.setSleepStart(d.sleepStart());
                row.setSleepEnd(d.sleepEnd());
            }
            dropped += merge(d.deepSleepMinutes(), 0, 1_440, row::setDeepSleepMinutes);
            dropped += merge(d.remSleepMinutes(), 0, 1_440, row::setRemSleepMinutes);
            dropped += merge(d.lightSleepMinutes(), 0, 1_440, row::setLightSleepMinutes);
            dropped += merge(d.awakeMinutes(), 0, 1_440, row::setAwakeMinutes);
            dropped += merge(d.spo2Avg(), 70.0, 100.0, row::setSpo2Avg);
            dropped += merge(d.spo2Min(), 50.0, 100.0, row::setSpo2Min);
            dropped += merge(d.distanceKm(), 0.0, 200.0, row::setDistanceKm);
            dropped += merge(d.sleepScore(), 0, 100, row::setSleepScore);
            dropped += merge(d.energyScore(), 0, 100, row::setEnergyScore);
            dropped += merge(d.caloriesTotal(), 500, 10_000, row::setCaloriesTotal);
            dropped += merge(d.activeCalories(), 0, 6_000, row::setActiveCalories);
            dropped += merge(d.activeMinutes(), 0, 1_440, row::setActiveMinutes);
            dropped += merge(d.floors(), 0, 500, row::setFloors);
            if (d.hours() != null && !d.hours()
                                        .isEmpty()) {
                List<WearableHour> hours = new ArrayList<>();
                dropped += hours(d.hours(), hours);
                if (!hours.isEmpty()) {
                    row.setHours(WearableHour.toJson(hours));
                }
            }
            Instant now = Instant.now();
            row.setUpdatedAt(now);
            row.setPhoneSyncedAt(now);
            repository.save(row);
            saved++;
        }
        log.info("Dane z zegarka: zapisano {} dni, odrzucono {} wartości/dni", saved, dropped);
        return ResponseEntity.ok("Zapisano dni: %d%s".formatted(saved, dropped > 0 ? ", odrzucono: " + dropped : ""));
    }

    /** The day as Home Assistant's Health Connect sensors show it ({@link HomeAssistantWearableSync}), not saved. */
    @GetMapping("/home-assistant")
    public WearableDay homeAssistantPreview(@RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate date) {
        return homeAssistantSync.read(date);
    }

    /** Copies the day from Home Assistant into its row now (only empty fields); the job does it every night. */
    @PostMapping("/home-assistant")
    public List<String> homeAssistantSync(@RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate date) {
        return homeAssistantSync.sync(date);
    }

    /** When the phone app last synced and the newest day with real hourly steps (last 60 days); for the app's "Inne" tab. */
    @GetMapping("/status")
    public WearableStatus status() {
        LocalDate today = LocalDate.now();
        return WearableStatus.of(repository.findAllByDateBetweenOrderByDateAsc(today.minusDays(60), today.plusDays(1)));
    }

    /** Stored days of the last {@code days} days, oldest first. */
    @GetMapping
    public List<WearableDaily> list(@RequestParam(defaultValue = "30") int days) {
        LocalDate today = LocalDate.now();
        return repository.findAllByDateBetweenOrderByDateAsc(today.minusDays(Math.max(1, Math.min(days, 400))),
                                                             today.plusDays(1));
    }

    /**
     * Valid hours (0-23, one per hour, sorted) with out-of-range values nulled into {@code out}.
     *
     * @return how many hours or values were dropped
     */
    static int hours(List<WearableHour> in, List<WearableHour> out) {
        int dropped = 0;
        TreeMap<Integer, WearableHour> byHour = new TreeMap<>();
        for (WearableHour h : in) {
            if (h == null || h.hour() < 0 || h.hour() > 23) {
                dropped++;
                continue;
            }
            Integer[] v = {h.steps(), h.hrAvg(), h.hrMin(), h.hrMax(), h.activeMinutes()};
            int[][] range = {{0, 20_000}, {25, 230}, {25, 230}, {25, 230}, {0, 60}};
            for (int i = 0; i < v.length; i++) {
                if (v[i] != null && (v[i] < range[i][0] || v[i] > range[i][1])) {
                    v[i] = null;
                    dropped++;
                }
            }
            WearableHour clean = new WearableHour(h.hour(), v[0], v[1], v[2], v[3], v[4]);
            if (!clean.isEmpty()) {
                byHour.put(h.hour(), clean);
            }
        }
        out.addAll(byHour.values());
        return dropped;
    }

    /** @return 1 when the value was out of range and dropped */
    private static <T extends Comparable<T>> int merge(T value, T min, T max, Consumer<T> setter) {
        if (value == null) {
            return 0;
        }
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            return 1;
        }
        setter.accept(value);
        return 0;
    }
}
