package pl.diabetes.calculator.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import pl.diabetes.calculator.injection.InjectionEvents.InjectionEvent;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.data.GlucoseSeries;
import pl.diabetes.calculator.report.data.InsulinDelivery;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.report.data.MealEpisodeBuilder;
import pl.diabetes.calculator.report.data.ProfileTimeline;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.data.TherapyProfile;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongToIntFunction;

/**
 * Synthetic report data: a profile with basal 1.0 U/h, IC 10 g/U, ISF 50 mg/dl/U, readings every 5 minutes from a
 * glucose function, and treatments added by the test.
 */
public class ReportFixture {

    public static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    public static final long MIN = 60_000L;
    public static final long HOUR = 3_600_000L;

    public final Instant end;
    public final Instant start;
    public final List<GlucoseEntry> entries = new ArrayList<>();
    public final List<Treatment> treatments = new ArrayList<>();
    public final List<MealHistory> history = new ArrayList<>();
    public final List<InjectionEvent> injections = new ArrayList<>();
    public final List<ReportData.UserNote> notes = new ArrayList<>();
    public final List<HealthRecord> records = new ArrayList<>();
    public final List<LoopState> loopStates = new ArrayList<>();
    public final List<WearableDaily> wearable = new ArrayList<>();
    public final List<pl.diabetes.calculator.model.entity.WellbeingCheckin> wellbeing = new ArrayList<>();

    /** A check-in with WHO-5 items all {@code who5Item}, stress {@code stress}, other sliders 5. */
    public static pl.diabetes.calculator.model.entity.WellbeingCheckin checkin(LocalDate weekStart, int who5Item,
                                                                              int stress, LocalDate... worseDays) {
        var c = new pl.diabetes.calculator.model.entity.WellbeingCheckin();
        c.setWeekStart(weekStart);
        c.setWho5(new ArrayList<>(List.of(who5Item, who5Item, who5Item, who5Item, who5Item)));
        c.setStress(stress);
        c.setEnergy(5);
        c.setSleepQuality(5);
        c.setDiabetesBurden(5);
        c.setWorseDays(new ArrayList<>(List.of(worseDays)));
        return c;
    }

    /** @param days history length; the report ends at midnight (local) after {@code lastDay} */
    public ReportFixture(LocalDate lastDay, int days) {
        end = lastDay.plusDays(1)
                     .atStartOfDay(ZONE)
                     .toInstant();
        start = end.minusMillis(days * ReportData.DAY);
    }

    public long at(LocalDate day, int hour, int minute) {
        return day.atStartOfDay(ZONE)
                  .toInstant()
                  .toEpochMilli() + hour * HOUR + minute * MIN;
    }

    public ReportFixture glucose(LongToIntFunction bg) {
        for (long t = start.toEpochMilli(); t < end.toEpochMilli(); t += 5 * MIN) {
            entries.add(new GlucoseEntry(t, bg.applyAsInt(t), "sgv"));
        }
        return this;
    }

    public static Treatment treatment(String eventType, long date) {
        Treatment t = new Treatment();
        t.setEventType(eventType);
        t.setDate(date);
        return t;
    }

    public ReportFixture carbs(long date, double grams, String notes) {
        Treatment t = treatment("Meal Bolus", date);
        t.setCarbs(grams);
        t.setNotes(notes);
        t.setApp("diabetes-calculator");
        treatments.add(t);
        return this;
    }

    public ReportFixture extendedCarbs(long date, double grams, int minutes, String notes) {
        Treatment t = treatment("Meal Bolus", date);
        t.setCarbs(grams);
        t.setDuration((double) minutes);
        t.setNotes(notes);
        t.setApp("diabetes-calculator");
        treatments.add(t);
        return this;
    }

    public ReportFixture bolus(long date, double units) {
        Treatment t = treatment("Meal Bolus", date);
        t.setInsulin(units);
        t.setType("NORMAL");
        treatments.add(t);
        return this;
    }

    public ReportFixture smb(long date, double units) {
        Treatment t = treatment("Correction Bolus", date);
        t.setInsulin(units);
        t.setType("SMB");
        treatments.add(t);
        return this;
    }

    public ReportFixture tempBasal(long date, double rate, int minutes) {
        Treatment t = treatment("Temp Basal", date);
        t.setRate(rate);
        t.setDurationInMilliseconds(minutes * MIN);
        treatments.add(t);
        return this;
    }

    public static TherapyProfile profile() {
        ObjectMapper mapper = new ObjectMapper();
        return TherapyProfile.parse("test", mapper.valueToTree(Map.of(
                "dia", 7,
                "basal", List.of(Map.of("time", "00:00", "timeAsSeconds", 0, "value", 1.0)),
                "carbratio", List.of(Map.of("time", "00:00", "timeAsSeconds", 0, "value", 10)),
                "sens", List.of(Map.of("time", "00:00", "timeAsSeconds", 0, "value", 50)),
                "target_low", List.of(Map.of("time", "00:00", "timeAsSeconds", 0, "value", 100)),
                "target_high", List.of(Map.of("time", "00:00", "timeAsSeconds", 0, "value", 100)))));
    }

    public ReportData build() {
        ProfileTimeline profiles = new ProfileTimeline(Map.of("test", profile()), "test", treatments, ZONE);
        long contextStart = start.toEpochMilli() - ReportData.DAY;
        return new ReportData(ZONE, start, end.minusMillis(ReportData.WEEK), end, new GlucoseSeries(entries),
                              treatments, new InsulinDelivery(contextStart, end.toEpochMilli(), treatments, profiles),
                              profiles, MealEpisodeBuilder.build(treatments, history, ZONE), injections, null, notes,
                              records, loopStates, null, wearable, HealthRecordType.defaultCodes(), wellbeing);
    }
}
