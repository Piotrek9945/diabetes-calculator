package pl.diabetes.calculator.report.data;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.injection.InjectionEvents;
import pl.diabetes.calculator.injection.InjectionEvents.InjectionEvent;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.entity.MealBolus;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.entity.ProfileNote;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.model.nightscout.response.ProfileResponse;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.HealthRecordTypeService;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.MealBolusRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;
import pl.diabetes.calculator.repository.ProfileNoteRepository;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.repository.WellbeingCheckinRepository;
import pl.diabetes.calculator.model.entity.WellbeingCheckin;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads all report inputs once. Treatments start a day before the history so insulin and meals at its start have
 * their context.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ReportDataLoader {

    private static final DateTimeFormatter NOTE_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final NightscoutReadClient nightscout;
    private final InjectionEvents localizator;
    private final MealHistoryRepository mealHistoryRepository;
    private final ProfileNoteRepository profileNoteRepository;
    private final HealthRecordRepository healthRecordRepository;
    private final WearableDailyRepository wearableRepository;
    private final HealthRecordTypeService typeService;
    private final ReportProperties properties;
    private final WellbeingCheckinRepository wellbeingRepository;
    private final MealBolusRepository mealBolusRepository;

    public ReportData load(Instant end) {
        return load(end, properties.getLoopDays());
    }

    /** @param loopDays days of AAPS loop states (devicestatus) before {@code end}; the monthly report needs its period */
    public ReportData load(Instant end, int loopDays) {
        ZoneId zone = properties.zoneId();
        Instant historyStart = end.minusMillis(properties.getHistoryDays() * ReportData.DAY);
        Instant weekStart = ReportData.weekBefore(end, zone);
        Instant contextStart = historyStart.minusMillis(ReportData.DAY);

        List<GlucoseEntry> entries = nightscout.getEntries(historyStart, end);
        List<Treatment> treatments = nightscout.getTreatments(contextStart, end);
        ProfileTimeline profiles = profiles(treatments, zone);
        InsulinDelivery insulin = new InsulinDelivery(contextStart.toEpochMilli(), end.toEpochMilli(), treatments,
                                                      profiles);
        List<MealHistory> history = mealHistoryRepository.findAllByDateBetween(
                LocalDateTime.ofInstant(contextStart, ZoneId.systemDefault()),
                LocalDateTime.ofInstant(end, ZoneId.systemDefault()));
        List<MealEpisode> meals = MealEpisodeBuilder.build(treatments, history, zone);

        List<InjectionEvent> injections = List.of();
        String localizatorError = null;
        try {
            injections = localizator.getEvents(properties.getHistoryDays() + 30);
        } catch (RuntimeException e) {
            log.warn("Raport: lokalizator wkłuć niedostępny: {}", e.getMessage());
            localizatorError = e.getMessage();
        }
        List<LoopState> loopStates = List.of();
        String loopError = null;
        try {
            loopStates = loopStates(end.minusMillis(loopDays * ReportData.DAY), end);
        } catch (RuntimeException e) {
            log.warn("Raport: devicestatus z Nightscout niedostępny: {}", e.getMessage());
            loopError = e.getMessage();
        }
        List<WearableDaily> wearable = wearableRepository
                .findAllByDateBetweenOrderByDateAsc(historyStart.atZone(zone)
                                                                .toLocalDate(), end.atZone(zone)
                                                                                   .toLocalDate());
        LocalDate endWeek = end.atZone(zone)
                               .toLocalDate()
                               .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<WellbeingCheckin> wellbeing = wellbeingRepository.findAllByWeekStartBetweenOrderByWeekStartDesc(
                endWeek.minusWeeks(ReportData.WELLBEING_WEEKS), endWeek);
        List<MealBolus> mealBoluses = mealBolusRepository.findAllByCreatedAtBetweenOrderByCreatedAtAsc(historyStart,
                                                                                                  end);
        log.info("Raport: {} odczytów CGM, {} zabiegów, {} posiłków, {} wkłuć, {} stanów pętli, {} dni z zegarka, "
                         + "{} ankiet samopoczucia", entries.size(), treatments.size(), meals.size(), injections.size(),
                 loopStates.size(), wearable.size(), wellbeing.size());
        return new ReportData(zone, historyStart, weekStart, end, new GlucoseSeries(entries), treatments, insulin,
                              profiles, meals, injections, localizatorError, notes(treatments, historyStart),
                              healthRecords(), loopStates, loopError, wearable, typeService.currentCodes(), wellbeing,
                              mealBoluses);
    }

    private List<LoopState> loopStates(Instant from, Instant end) {
        List<LoopState> states = new ArrayList<>();
        for (JsonNode doc : nightscout.getDeviceStatuses(from, end, LoopState.FIELDS)) {
            LoopState s = LoopState.parse(doc);
            if (s != null) {
                states.add(s);
            }
        }
        return LoopState.distinctByTime(states);
    }

    private ProfileTimeline profiles(List<Treatment> treatments, ZoneId zone) {
        Map<String, TherapyProfile> profiles = new LinkedHashMap<>();
        String defaultName = null;
        List<ProfileResponse> responses = nightscout.getProfiles();
        if (!responses.isEmpty() && responses.get(0)
                                             .getStore() != null) {
            ProfileResponse latest = responses.get(0);
            defaultName = latest.getDefaultProfile();
            Iterator<Map.Entry<String, JsonNode>> it = latest.getStore()
                                                             .fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                profiles.put(e.getKey(), TherapyProfile.parse(e.getKey(), e.getValue()));
            }
        }
        return new ProfileTimeline(profiles, defaultName, treatments, zone);
    }

    private List<ReportData.UserNote> notes(List<Treatment> treatments, Instant from) {
        List<ReportData.UserNote> notes = new ArrayList<>();
        for (Treatment t : treatments) {
            if (t.getDate() != null && t.getDate() >= from.toEpochMilli() && t.getNotes() != null && !t.getNotes()
                                                                                                         .isBlank()
                    && (t.is("Note") || t.is("Exercise") || t.is("Announcement"))) {
                notes.add(new ReportData.UserNote(Instant.ofEpochMilli(t.getDate()), "Nightscout " + t.getEventType(),
                                                  t.getNotes()));
            }
        }
        for (ProfileNote note : profileNoteRepository.findAll()) {
            try {
                Instant time = LocalDateTime.parse(note.getDate(), NOTE_DATE)
                                            .atZone(ZoneId.systemDefault())
                                            .toInstant();
                if (!time.isBefore(from) && note.getNote() != null) {
                    notes.add(new ReportData.UserNote(time, "notatka", note.getNote()));
                }
            } catch (RuntimeException e) {
                log.debug("Pominięto notatkę z nieczytelną datą: {}", note.getDate());
            }
        }
        notes.sort(Comparator.comparing(ReportData.UserNote::time));
        return notes;
    }

    private List<HealthRecord> healthRecords() {
        return healthRecordRepository.findAllByOrderByDateAsc();
    }
}
