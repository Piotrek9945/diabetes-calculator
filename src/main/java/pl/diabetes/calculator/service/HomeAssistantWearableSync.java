package pl.diabetes.calculator.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.client.HomeAssistantReadClient;
import pl.diabetes.calculator.client.HomeAssistantReadClient.State;
import pl.diabetes.calculator.controller.WearableDailyController.WearableDay;
import pl.diabetes.calculator.model.WearableHour;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.repository.WearableDailyRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Copies a finished day of the phone's Health Connect sensors in Home Assistant (companion app,
 * {@code home-assistant.health-prefix}) into {@code wearable_daily} every night, so the reports have the day even when
 * the phone app did not sync. Only empty fields are filled: the phone app's values (Samsung Health scores, its own
 * aggregation) always win, and the phone app replaces HA values when it sends the same field later. HA keeps history
 * for about 10 days, so a missed night can be repeated through {@code POST /wearable-daily/home-assistant?date=}.
 */
@Slf4j
@Service
public class HomeAssistantWearableSync {

    /** A sleep session counts for the date it ends on when it ends before this (as in the phone app). */
    static final LocalTime SLEEP_END_CUTOFF = LocalTime.of(14, 0);
    static final String[] SUFFIXES = {"daily_steps", "daily_distance", "daily_floors", "heart_rate",
            "resting_heart_rate", "sleep_duration", "deep_sleep_duration", "light_sleep_duration", "rem_sleep_duration",
            "sleep_start", "sleep_end", "body_fat", "weight", "oxygen_saturation", "systolic_blood_pressure",
            "diastolic_blood_pressure"};

    private final HomeAssistantReadClient homeAssistant;
    private final WearableDailyRepository repository;
    private final ReportProperties reportProperties;
    private final String prefix;
    private final boolean enabled;

    public HomeAssistantWearableSync(HomeAssistantReadClient homeAssistant, WearableDailyRepository repository,
                                     ReportProperties reportProperties,
                                     @Value("${home-assistant.health-prefix:sensor.sm_g990b2_}") String prefix,
                                     @Value("${home-assistant.wearable-sync:true}") boolean enabled) {
        this.homeAssistant = homeAssistant;
        this.repository = repository;
        this.reportProperties = reportProperties;
        this.prefix = prefix;
        this.enabled = enabled;
    }

    /** Every night: yesterday, finished. */
    @Scheduled(cron = "0 20 0 * * *", zone = "Europe/Warsaw")
    public void syncYesterday() {
        if (!enabled || !homeAssistant.isConfigured()) {
            return;
        }
        try {
            sync(LocalDate.now(reportProperties.zoneId())
                          .minusDays(1));
        } catch (RuntimeException e) {
            log.warn("Dane z Home Assistant do wearable_daily nie zostały skopiowane: {}", e.getMessage());
        }
    }

    /** The day as read from Home Assistant, without saving. */
    public WearableDay read(LocalDate date) {
        ZoneId zone = reportProperties.zoneId();
        Instant from = date.atStartOfDay(zone)
                           .toInstant();
        Instant to = date.plusDays(1)
                         .atStartOfDay(zone)
                         .toInstant();
        List<String> ids = new ArrayList<>();
        for (String suffix : SUFFIXES) {
            ids.add(prefix + suffix);
        }
        return compute(date, zone, homeAssistant.history(ids, from, to), prefix);
    }

    /** Reads the day and fills the empty fields of its row. @return the fields that were filled */
    public List<String> sync(LocalDate date) {
        WearableDay day = read(date);
        WearableDaily row = repository.findById(date)
                                      .orElseGet(() -> {
                                          WearableDaily r = new WearableDaily();
                                          r.setDate(date);
                                          return r;
                                      });
        List<String> filled = fill(row, day);
        if (!filled.isEmpty()) {
            row.setUpdatedAt(Instant.now());
            repository.save(row);
        }
        log.info("Dane z Home Assistant za {}: uzupełniono {}", date, filled.isEmpty() ? "nic" : filled);
        return filled;
    }

    static List<String> fill(WearableDaily row, WearableDay d) {
        List<String> filled = new ArrayList<>();
        fill(filled, "steps", row::getSteps, row::setSteps, d.steps());
        fill(filled, "distanceKm", row::getDistanceKm, row::setDistanceKm, d.distanceKm());
        fill(filled, "floors", row::getFloors, row::setFloors, d.floors());
        fill(filled, "avgHeartRate", row::getAvgHeartRate, row::setAvgHeartRate, d.avgHeartRate());
        fill(filled, "restingHeartRate", row::getRestingHeartRate, row::setRestingHeartRate, d.restingHeartRate());
        fill(filled, "sleepMinutes", row::getSleepMinutes, row::setSleepMinutes, d.sleepMinutes());
        fill(filled, "deepSleepMinutes", row::getDeepSleepMinutes, row::setDeepSleepMinutes, d.deepSleepMinutes());
        fill(filled, "lightSleepMinutes", row::getLightSleepMinutes, row::setLightSleepMinutes,
             d.lightSleepMinutes());
        fill(filled, "remSleepMinutes", row::getRemSleepMinutes, row::setRemSleepMinutes, d.remSleepMinutes());
        if (row.getSleepStart() == null && row.getSleepEnd() == null && d.sleepStart() != null
                && d.sleepEnd() != null) {
            row.setSleepStart(d.sleepStart());
            row.setSleepEnd(d.sleepEnd());
            filled.add("sleepStart/End");
        }
        fill(filled, "bodyFatPct", row::getBodyFatPct, row::setBodyFatPct, d.bodyFatPct());
        fill(filled, "weightKg", row::getWeightKg, row::setWeightKg, d.weightKg());
        fill(filled, "spo2Avg", row::getSpo2Avg, row::setSpo2Avg, d.spo2Avg());
        fill(filled, "bpSystolic", row::getBpSystolic, row::setBpSystolic, d.bpSystolic());
        fill(filled, "bpDiastolic", row::getBpDiastolic, row::setBpDiastolic, d.bpDiastolic());
        if (WearableHour.parse(row.getHours())
                        .isEmpty() && d.hours() != null && !d.hours()
                                                                .isEmpty()) {
            row.setHours(WearableHour.toJson(d.hours()));
            filled.add("hours");
        }
        return filled;
    }

    private static <T> void fill(List<String> filled, String name, Supplier<T> current, Consumer<T> setter, T value) {
        if (current.get() == null && value != null) {
            setter.accept(value);
            filled.add(name);
        }
    }

    /**
     * The day from the sensors' history (each list starts with the state at midnight):
     * <ul>
     * <li>steps, distance, floors: the last report of the day's running total (Health Connect daily total);</li>
     * <li>hours: steps as increments of the running total per local clock hour (a drop at midnight starts from 0),
     * heart rate mean/min/max of the readings in the hour; the day's mean heart rate from all readings;</li>
     * <li>sleep: the session ending on this date before 14:00 (the last session sensors, read while they show it);
     * minutes asleep = deep + light + REM when all are known, else the session duration;</li>
     * <li>resting heart rate, body fat, weight, SpO2, blood pressure: only a value measured (changed) this day.</li>
     * </ul>
     */
    static WearableDay compute(LocalDate date, ZoneId zone, Map<String, List<State>> h, String prefix) {
        List<State> steps = h.getOrDefault(prefix + "daily_steps", List.of());
        List<State> heart = h.getOrDefault(prefix + "heart_rate", List.of());
        Instant dayStart = date.atStartOfDay(zone)
                               .toInstant();
        Double distance = last(h, prefix + "daily_distance");
        Double sumHeart = 0.0;
        int countHeart = 0;
        TreeMap<Integer, List<Double>> heartByHour = new TreeMap<>();
        for (State s : heart) {
            Double v = number(s.state());
            if (v != null && !s.time()
                               .isBefore(dayStart)) {
                heartByHour.computeIfAbsent(hour(s.time(), zone), k -> new ArrayList<>())
                           .add(v);
                sumHeart += v;
                countHeart++;
            }
        }
        TreeMap<Integer, Double> stepsByHour = new TreeMap<>();
        Double previous = null;
        for (State s : steps) {
            Double v = number(s.state());
            if (v == null) {
                continue;
            }
            if (previous != null && !s.time()
                                      .isBefore(dayStart)) {
                double increment = v >= previous ? v - previous : v;
                stepsByHour.merge(hour(s.time(), zone), increment, Double::sum);
            }
            previous = v;
        }
        List<WearableHour> hours = new ArrayList<>();
        for (int hr = 0; hr < 24; hr++) {
            Double st = stepsByHour.get(hr);
            List<Double> hrs = heartByHour.get(hr);
            WearableHour hour = new WearableHour(hr, st == null ? null : (int) Math.round(st),
                                                 hrs == null ? null : (int) Math.round(hrs.stream()
                                                                                          .mapToDouble(Double::doubleValue)
                                                                                          .average()
                                                                                          .orElse(0)),
                                                 hrs == null ? null : (int) Math.round(hrs.stream()
                                                                                          .mapToDouble(Double::doubleValue)
                                                                                          .min()
                                                                                          .orElse(0)),
                                                 hrs == null ? null : (int) Math.round(hrs.stream()
                                                                                          .mapToDouble(Double::doubleValue)
                                                                                          .max()
                                                                                          .orElse(0)));
            if (!hour.isEmpty()) {
                hours.add(hour);
            }
        }
        Sleep sleep = sleep(date, zone, h, prefix);
        Double fat = measured(h, prefix + "body_fat", dayStart);
        Double weight = measured(h, prefix + "weight", dayStart);
        Double weightKg = weight == null ? null : weight > 1000 ? weight / 1000 : weight; // grams or kg
        Double steps0 = last(h, prefix + "daily_steps");
        return new WearableDay(date, toInt(steps0), null, sleep.asleep(), toInt(measured(h, prefix
                + "resting_heart_rate", dayStart)), countHeart == 0 ? null : (int) Math.round(sumHeart / countHeart),
                               toInt(measured(h, prefix + "systolic_blood_pressure", dayStart)),
                               toInt(measured(h, prefix + "diastolic_blood_pressure", dayStart)), weightKg, fat,
                               sleep.start(), sleep.end(), sleep.deep(), sleep.rem(), sleep.light(), null,
                               measured(h, prefix + "oxygen_saturation", dayStart), null,
                               distance == null ? null : Math.round(distance) / 1000.0, hours, null, null, null, null,
                               null, toInt(last(h, prefix + "daily_floors")));
    }

    record Sleep(Integer asleep, LocalTime start, LocalTime end, Integer deep, Integer light, Integer rem) {
    }

    static Sleep sleep(LocalDate date, ZoneId zone, Map<String, List<State>> h, String prefix) {
        List<State> ends = h.getOrDefault(prefix + "sleep_end", List.of());
        Instant until = null;
        LocalDateTime end = null;
        for (int i = ends.size() - 1; i >= 0 && end == null; i--) {
            LocalDateTime local = dateTime(ends.get(i)
                                               .state(), zone);
            if (local != null && local.toLocalDate()
                                      .equals(date) && local.toLocalTime()
                                                            .isBefore(SLEEP_END_CUTOFF)) {
                end = local;
                until = Instant.MAX;
                for (int j = i + 1; j < ends.size(); j++) { // the next session replaces the sensors' values
                    if (!ends.get(j)
                             .state()
                             .equals(ends.get(i)
                                         .state())) {
                        until = ends.get(j)
                                    .time();
                        break;
                    }
                }
            }
        }
        if (end == null) {
            return new Sleep(null, null, null, null, null, null);
        }
        Integer duration = toInt(lastBefore(h, prefix + "sleep_duration", until));
        Integer deep = toInt(lastBefore(h, prefix + "deep_sleep_duration", until));
        Integer light = toInt(lastBefore(h, prefix + "light_sleep_duration", until));
        Integer rem = toInt(lastBefore(h, prefix + "rem_sleep_duration", until));
        List<State> starts = h.getOrDefault(prefix + "sleep_start", List.of());
        LocalDateTime start = null;
        for (State s : starts) {
            if (s.time()
                 .isBefore(until)) {
                LocalDateTime local = dateTime(s.state(), zone);
                if (local != null && local.isBefore(end)) {
                    start = local;
                }
            }
        }
        Integer asleep = deep != null && light != null && rem != null ? deep + light + rem : duration;
        return new Sleep(asleep, start == null ? null : start.toLocalTime(), end.toLocalTime(), deep, light, rem);
    }

    private static Double last(Map<String, List<State>> h, String entity) {
        return lastBefore(h, entity, Instant.MAX);
    }

    private static Double lastBefore(Map<String, List<State>> h, String entity, Instant until) {
        Double value = null;
        for (State s : h.getOrDefault(entity, List.of())) {
            Double v = number(s.state());
            if (v != null && s.time()
                              .isBefore(until)) {
                value = v;
            }
        }
        return value;
    }

    /**
     * The last new measurement this day: a numeric value that differs from the numeric value before it. The first
     * numeric value is only the baseline, because a sensor that appears or comes back after "unavailable" (new sensor,
     * HA or phone restart) gets a new change time without a new measurement. The same value measured again is missed.
     */
    private static Double measured(Map<String, List<State>> h, String entity, Instant dayStart) {
        Double value = null;
        Double previous = null;
        for (State s : h.getOrDefault(entity, List.of())) {
            Double v = number(s.state());
            if (v == null) {
                continue;
            }
            if (previous != null && !v.equals(previous) && !s.changed()
                                                              .isBefore(dayStart)) {
                value = v;
            }
            previous = v;
        }
        return value;
    }

    private static int hour(Instant time, ZoneId zone) {
        return time.atZone(zone)
                   .getHour();
    }

    static LocalDateTime dateTime(String state, ZoneId zone) {
        try {
            return OffsetDateTime.parse(state)
                                 .atZoneSameInstant(zone)
                                 .toLocalDateTime();
        } catch (RuntimeException e) {
            try {
                return LocalDateTime.parse(state);
            } catch (RuntimeException e2) {
                return null;
            }
        }
    }

    static Double number(String state) {
        try {
            double v = Double.parseDouble(state);
            return Double.isFinite(v) ? v : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Integer toInt(Double value) {
        return value == null ? null : (int) Math.round(value);
    }
}
