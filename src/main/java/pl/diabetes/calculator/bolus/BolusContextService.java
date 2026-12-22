package pl.diabetes.calculator.bolus;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.config.MealBolusReminderProperties;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.model.nightscout.response.ProfileResponse;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.report.data.ProfileTimeline;
import pl.diabetes.calculator.report.data.TherapyProfile;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads what the meal bolus proposal needs from Nightscout: the profile in effect with the active Profile Switch and its
 * insulin curve, the CGM readings and treatments of the last DIA (newest reading and its 15-minute change, the
 * {@link InsulinBalance}), and the newest AAPS loop run (basal IOB, ISF, target). Each part that fails
 * or is too old is left out and named in {@link BolusContext#missing()}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BolusContextService {

    /** Profile Switches this far back are read (an older permanent switch is not seen; the default profile is used). */
    static final Duration SWITCH_LOOKBACK = Duration.ofDays(30);
    private static final long MIN = 60_000L;

    private final NightscoutReadClient nightscout;
    private final MealBolusProperties properties;
    private final StepsService stepsService;
    private final ReportProperties reportProperties;
    private final MealBolusReminderProperties reminderProperties;

    /** The context now, without foods of a request (the reminder, the meal view). */
    public BolusContext load(Instant now) {
        return load(now, List.of());
    }

    /**
     * @param justAdded the foods the request added now: those whose carbs entry did not reach Nightscout count in the
     *                  carb need with age 0
     */
    public BolusContext load(Instant now, List<SingleFoodQueryResult> justAdded) {
        List<String> missing = new ArrayList<>();
        ProfileTimeline timeline = null;
        try {
            timeline = timeline(now);
        } catch (RuntimeException e) {
            log.warn("Meal bolus: profile failed", e);
        }
        ProfileTimeline.Effective profile = timeline == null ? null : timeline.at(now.toEpochMilli());
        if (profile == null) {
            missing.add("profil");
        }
        InsulinCurve curve = InsulinCurve.of(timeline == null ? null : timeline.insulinAt(now.toEpochMilli()));
        if (curve == null && profile != null) {
            missing.add("insulina");
        }
        // without the insulin only the newest readings are needed (no balance)
        Instant from = curve == null ? now.minus(Duration.ofMinutes(30)) : now.minusMillis(curve.diaMillis());
        List<GlucoseEntry> entries = List.of();
        try {
            entries = nightscout.getEntries(from, now.plusSeconds(60));
        } catch (RuntimeException e) {
            log.warn("Meal bolus: CGM readings failed", e);
        }
        Integer[] glucose = glucose(entries, now.toEpochMilli(), properties.getMaxBgAgeMinutes());
        Integer bg = glucose[0];
        Double delta15 = glucose[1] == null ? null : glucose[1].doubleValue();
        if (bg == null) {
            missing.add("CGM");
        }
        LoopState loop = null;
        try {
            loop = newestRun(nightscout.getDeviceStatuses(now.minus(Duration.ofMinutes(properties.getMaxLoopAgeMinutes())),
                                                          now.plusSeconds(60), LoopState.FIELDS));
        } catch (RuntimeException e) {
            log.warn("Meal bolus: loop state failed", e);
        }
        if (loop == null) {
            missing.add("pętla");
        }
        Double carbRatio = profile == null ? null : profile.carbRatio();
        InsulinBalance balance = null;
        if (curve != null) {
            try {
                List<Treatment> treatments = nightscout.getTreatments(from, now.plusSeconds(60));
                if (carbRatio != null && carbRatio > 0) {
                    balance = withUnsent(InsulinBalance.of(treatments, entries, carbRatio, curve,
                                                           reminderProperties.getIgnoredFoodNames(), now),
                                         treatments, justAdded, carbRatio);
                }
            } catch (RuntimeException e) {
                log.warn("Meal bolus: treatments failed", e);
                missing.add("zabiegi");
            }
        }
        Double isf = loop != null && loop.isf() != null ? loop.isf() : profile == null ? null : profile.sensitivity();
        Double target = loop != null && loop.targetBg() != null ? loop.targetBg()
                : profile == null ? null : (profile.targetLow() + profile.targetHigh()) / 2;
        Integer steps = stepsService.stepsLastHour(now);
        if (steps == null && properties.isActivityEnabled()) {
            missing.add("kroki");
        }
        return new BolusContext(now, bg, delta15, loop == null ? null : loop.iob(), loop == null ? null : loop.cob(),
                                isf, target, carbRatio, profile == null ? null : profile.percentage(),
                                List.copyOf(missing), steps, loop == null ? null : loop.isfForCarbs(),
                                loop == null ? null : loop.basalIob(), balance,
                                bg == null ? null : readingAt(entries));
    }

    /**
     * Adds the request's foods whose carbs entry is not in Nightscout, at age 0. A food without an identifier whose
     * composition note is in an entry since it was added (the write timed out after Nightscout stored it) counts once.
     */
    static InsulinBalance withUnsent(InsulinBalance balance, List<Treatment> treatments,
                                     List<SingleFoodQueryResult> justAdded, double carbRatio) {
        double carbs = justAdded.stream()
                                .filter(f -> f.getNightscoutCarbId() == null && f.getCarbEquivalent() != null)
                                .filter(f -> !inNightscout(f, treatments))
                                .mapToDouble(f -> f.getCarbEquivalent()
                                                   .getGrams())
                                .sum();
        if (carbs <= 0) {
            return balance;
        }
        return new InsulinBalance(balance.carbNeed() + carbs / carbRatio, balance.carbs() + carbs, balance.bolusIob(),
                                  balance.lastManualBolus(), balance.hypoTreatments());
    }

    private static boolean inNightscout(SingleFoodQueryResult food, List<Treatment> treatments) {
        String note = food.getNightscoutFoodCompositionNote(false);
        long since = food.getAddedAt()
                         .minus(MealsSinceBolus.CLOCK_TOLERANCE)
                         .toEpochMilli();
        return note != null && !note.isBlank() && treatments.stream()
                                                            .anyMatch(t -> t.getCarbs() != null && t.getCarbs() > 0
                                                                    && t.getDate() != null && t.getDate() >= since
                                                                    && t.getNotes() != null
                                                                    && t.getNotes().contains(note));
    }

    /**
     * @return {newest reading if not older than {@code maxAgeMinutes}, its change against the reading 12-18 min
     * before it (null without one)}
     */
    static Integer[] glucose(List<GlucoseEntry> entries, long now, int maxAgeMinutes) {
        List<GlucoseEntry> valid = entries.stream()
                                          .filter(e -> e.getSgv() != null && e.getSgv() > 0)
                                          .sorted(Comparator.comparingLong(GlucoseEntry::getDate))
                                          .toList();
        if (valid.isEmpty()) {
            return new Integer[]{null, null};
        }
        GlucoseEntry newest = valid.get(valid.size() - 1);
        if (now - newest.getDate() > maxAgeMinutes * MIN) {
            return new Integer[]{null, null};
        }
        GlucoseEntry before = valid.stream()
                                   .filter(e -> Math.abs(newest.getDate() - 15 * MIN - e.getDate()) <= 3 * MIN)
                                   .min(Comparator.comparingLong(e -> Math.abs(newest.getDate() - 15 * MIN - e.getDate())))
                                   .orElse(null);
        return new Integer[]{newest.getSgv(), before == null ? null : newest.getSgv() - before.getSgv()};
    }

    /** The time of the newest valid reading (the one {@link #glucose} returns as the BG); null without one. */
    static Instant readingAt(List<GlucoseEntry> entries) {
        return entries.stream()
                      .filter(e -> e.getSgv() != null && e.getSgv() > 0)
                      .map(GlucoseEntry::getDate)
                      .max(Long::compare)
                      .map(Instant::ofEpochMilli)
                      .orElse(null);
    }

    /** The newest loop run among the device statuses; null without one. */
    public static LoopState newestRun(List<JsonNode> docs) {
        return docs.stream()
                   .map(LoopState::parse)
                   .filter(s -> s != null && s.isLoopRun())
                   .max(Comparator.comparingLong(LoopState::time))
                   .orElse(null);
    }

    private ProfileTimeline timeline(Instant now) {
        List<ProfileResponse> responses = nightscout.getProfiles();
        ProfileResponse latest = responses.stream()
                                          .filter(r -> r.getStore() != null && r.getDate() != null)
                                          .max(Comparator.comparing(ProfileResponse::getDate))
                                          .orElse(null);
        Map<String, TherapyProfile> profiles = new LinkedHashMap<>();
        String defaultName = null;
        if (latest != null) {
            defaultName = latest.getDefaultProfile();
            Iterator<Map.Entry<String, JsonNode>> it = latest.getStore()
                                                             .fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                profiles.put(e.getKey(), TherapyProfile.parse(e.getKey(), e.getValue()));
            }
        }
        List<Treatment> switches = nightscout.getTreatments(now.minus(SWITCH_LOOKBACK), now.plusSeconds(60),
                                                            "Profile Switch");
        ProfileTimeline timeline = new ProfileTimeline(profiles, defaultName, switches, reportProperties.zoneId());
        return timeline.hasProfile() ? timeline : null;
    }
}
