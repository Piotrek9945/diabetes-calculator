package pl.diabetes.calculator.report.data;

import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Which profile and percentage was active when, from AAPS {@code Profile Switch} treatments. A switch with duration 0 is
 * permanent; a temporary one ends after its duration and the previous permanent one applies again. Before the first
 * switch the default profile at 100% applies. AAPS scales basal by the percentage and divides IC and ISF by it, and
 * shifts the profile by {@code timeshift} hours (value at time t = profile value at t − timeshift, as AAPS 4.0.0
 * {@code getShiftedTimeSecs}).
 * <p>
 * A switch carries the profile AAPS switched to ({@code profileJson}) and the insulin ({@code icfg}); they win over
 * the Nightscout profile store, which holds only the newest version of each profile and often no DIA.
 */
public class ProfileTimeline {

    private static final Pattern SUFFIX = Pattern.compile("\\s*\\(\\d+%\\)\\s*$|\\s*\\(\\d+h\\)\\s*$");

    private final Map<String, TherapyProfile> profiles;
    private final TherapyProfile defaultProfile;
    private final List<Switch> switches;
    private final ZoneId zone;

    /**
     * @param values  the profile from the switch's {@code profileJson}, null when it had none
     * @param insulin the insulin from the switch's {@code icfg}, null when it had none
     */
    public record Switch(long start, long durationMillis, String profile, int percentage, int timeshift,
                         TherapyProfile values, InsulinConfig insulin) {

        public Switch(long start, long durationMillis, String profile, int percentage) {
            this(start, durationMillis, profile, percentage, 0, null, null);
        }

        boolean permanent() {
            return durationMillis <= 0;
        }
    }

    /** The profile in effect at a moment, already scaled by the percentage and shifted by the timeshift. */
    public record Effective(String name, int percentage, double basal, double carbRatio, double sensitivity,
                            double targetLow, double targetHigh) {

        public Effective(String name, int percentage, double basal, double carbRatio, double sensitivity,
                         double targetLow) {
            this(name, percentage, basal, carbRatio, sensitivity, targetLow, targetLow);
        }
    }

    /** One hour of the profile in effect on a day (values at hh:00, scaled like {@link Effective}). */
    public record HourValues(int hour, Double basal, Double carbRatio, Double sensitivity, Double targetLow,
                             Double targetHigh) {
    }

    public ProfileTimeline(Map<String, TherapyProfile> profiles, String defaultName, List<Treatment> treatments,
                           ZoneId zone) {
        this.profiles = profiles;
        this.defaultProfile = profiles.getOrDefault(defaultName, profiles.values()
                                                                         .stream()
                                                                         .findFirst()
                                                                         .orElse(null));
        this.zone = zone;
        this.switches = new ArrayList<>();
        for (Treatment t : treatments) {
            if (t.is("Profile Switch") && t.valid() && t.getDate() != null) {
                String name = t.getProfile() == null ? null : SUFFIX.matcher(t.getProfile())
                                                                    .replaceAll("")
                                                                    .trim();
                int pct = t.getPercentage() == null ? 100 : t.getPercentage();
                int shift = t.getTimeshift() == null ? 0 : t.getTimeshift();
                InsulinConfig insulin = InsulinConfig.parse(t.getIcfg());
                TherapyProfile values = TherapyProfile.fromProfileJson(name, t.getProfileJson());
                switches.add(new Switch(t.getDate(), t.durationMillis(), name, pct, shift, values, insulin));
            }
        }
        switches.sort(Comparator.comparingLong(Switch::start));
    }

    public boolean hasProfile() {
        return defaultProfile != null || switches.stream()
                                                 .anyMatch(s -> s.values() != null);
    }

    public List<Switch> switches() {
        return switches;
    }

    public Switch activeSwitch(long time) {
        for (int i = switches.size() - 1; i >= 0; i--) {
            Switch s = switches.get(i);
            if (s.start() > time) {
                continue;
            }
            if (s.permanent() || time < s.start() + s.durationMillis()) {
                return s;
            }
        }
        return null;
    }

    private TherapyProfile profileOf(Switch active) {
        TherapyProfile p;
        if (active != null && active.values() != null) {
            p = active.values();
        } else if (active != null && active.profile() != null) {
            p = profiles.getOrDefault(active.profile(), defaultProfile);
        } else {
            p = defaultProfile;
        }
        if (p == null) {
            // no profile store: the first switch that carried its profile
            p = switches.stream()
                        .map(Switch::values)
                        .filter(java.util.Objects::nonNull)
                        .findFirst()
                        .orElse(null);
        }
        return p;
    }

    public Effective at(long time) {
        Switch active = activeSwitch(time);
        TherapyProfile profile = profileOf(active);
        int pct = active == null ? 100 : active.percentage();
        int shift = active == null ? 0 : active.timeshift();
        LocalTime local = Instant.ofEpochMilli(time)
                                 .atZone(zone)
                                 .toLocalTime()
                                 .minusHours(shift);
        double factor = pct / 100.0;
        return new Effective(profile.name(), pct, profile.basalAt(local) * factor, profile.carbRatioAt(local) / factor,
                             profile.sensitivityAt(local) / factor, profile.targetLowAt(local),
                             profile.targetHighAt(local));
    }

    /** The 24 hours of the profile in effect on {@code day} (each hour as it was at hh:00), for the agent. */
    public List<HourValues> day(LocalDate day) {
        List<HourValues> hours = new ArrayList<>();
        if (!hasProfile()) {
            return hours;
        }
        for (int h = 0; h < 24; h++) {
            Effective e = at(day.atTime(h, 0)
                                .atZone(zone)
                                .toInstant()
                                .toEpochMilli());
            hours.add(new HourValues(h, round(e.basal(), 100), round(e.carbRatio(), 10), round(e.sensitivity(), 10),
                                     round(e.targetLow(), 1), round(e.targetHigh(), 1)));
        }
        return hours;
    }

    /** The insulin of the newest switch up to {@code time} that carried one, null when none did. */
    public InsulinConfig insulinAt(long time) {
        for (int i = switches.size() - 1; i >= 0; i--) {
            Switch s = switches.get(i);
            if (s.start() <= time && s.insulin() != null) {
                return s.insulin();
            }
        }
        return null;
    }

    /** DIA in hours of the profile in effect at {@code time}: the switch's insulin, else the profile's dia. */
    public Double diaAt(long time) {
        InsulinConfig insulin = insulinAt(time);
        if (insulin != null && insulin.diaHours() != null) {
            return insulin.diaHours();
        }
        TherapyProfile p = profileOf(activeSwitch(time));
        return p == null || Double.isNaN(p.dia()) ? null : p.dia();
    }

    private static Double round(double value, int scale) {
        return Double.isNaN(value) ? null : Math.round(value * scale) / (double) scale;
    }

    public TherapyProfile defaultProfile() {
        return defaultProfile;
    }

    public Map<String, TherapyProfile> profiles() {
        return profiles;
    }
}
