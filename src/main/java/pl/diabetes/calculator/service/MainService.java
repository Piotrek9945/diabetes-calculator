package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.cache.ProfileCache;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.client.HomeAssistantTodoistClient;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.client.TodoistTask;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.config.EquipmentProperties;
import pl.diabetes.calculator.model.ProfileEntity;
import pl.diabetes.calculator.model.entity.Equipment;
import pl.diabetes.calculator.model.entity.ProfileNote;
import pl.diabetes.calculator.model.response.EquipmentUsageTime;
import pl.diabetes.calculator.model.response.InitData;
import pl.diabetes.calculator.repository.EquipmentRepository;
import pl.diabetes.calculator.repository.ProfileNoteRepository;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;


@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class MainService {

    private final ProfileCache profileCache;
    private final DayStatisticsService dayStatisticsService;
    private final ProfileNoteRepository profileNoteRepository;
    private final EquipmentRepository equipmentRepository;
    private final NightscoutReadClient nightscoutReadClient;
    private final NightscoutWriteClient nightscoutWriteClient;
    private final EquipmentProperties equipmentProperties;
    private final HomeAssistantTodoistClient todoistClient;
    private final HomeAssistantClient homeAssistantClient;

    public Integer getInsulinInReservoir() {
        return nightscoutReadClient.getDeviceStatus()
                                   .get(0)
                                   .getPump()
                                   .getReservoir();
    }

    /** Nightscout event types that AndroidAPS maps to its cannula / insulin change (age counters). */
    static final String SITE_CHANGE = "Site Change";
    static final String INSULIN_CHANGE = "Insulin Change";
    static final String NEW_SENSOR_NOTE = "Założono nowy sensor CGM";
    static final String SENSOR_RESTART_NOTE = "Zrestartowano sensor %s";
    static final String TODOIST_FAILED = "Nie udało się dodać zadania w Todoist: ";
    /** Reminder after a sensor restart (formerly created by the Home Assistant "Restart sensora" automation). */
    static final TodoistTask SENSOR_REPLACEMENT_TASK = TodoistTask.builder()
                                                                  .content("Wymień sensor, działa już 7 dni od restartu")
                                                                  .project("Zadania")
                                                                  .dueDateString("in 7 days at 10:00")
                                                                  .priority(4)
                                                                  .description("""
                                                                          1. wstrzymać pętlę na 3 godziny
                                                                          2. odkleić sensor
                                                                          3. zmyć klej
                                                                          4. prysznic
                                                                          5. depilacja brzucha
                                                                          6. założyć nowy sensor po drugiej stronie brzucha
                                                                          7. wyłączyć wygładzanie wykładnicze
                                                                          """)
                                                                  .build();

    public EquipmentUsageTime getEquipmentUsageTime() {
        EquipmentUsageTime time = new EquipmentUsageTime(getEquipment(), equipmentProperties.getSensorName());
        time.setCannulaPrimeBolusUnits(equipmentProperties.getCannulaPrimeBolusUnits());
        return time;
    }

    /** The single equipment record; created with "now" for the cannula and the reservoir on first access. */
    private Equipment getEquipment() {
        List<Equipment> equipments = equipmentRepository.findAll();
        if (!equipments.isEmpty()) {
            return equipments.get(0);
        }
        Equipment newEquipment = new Equipment();
        newEquipment.setCannulaLastChangeTimestamp(System.currentTimeMillis());
        newEquipment.setReservoirLastChangeTimestamp(System.currentTimeMillis());
        return equipmentRepository.saveAndFlush(newEquipment);
    }

    /**
     * The infusion set timer starts again and the "time to change the infusion set" notification is withdrawn. A
     * "Site Change" goes to Nightscout first (AndroidAPS imports it and zeroes its cannula age); when Nightscout rejects
     * it, the timer is left as it was.
     */
    public void resetCannulaUsageTime() {
        nightscoutWriteClient.addTherapyEvent(SITE_CHANGE);
        Equipment equipment = getEquipment();
        equipment.setCannulaLastChangeTimestamp(System.currentTimeMillis());
        equipmentRepository.saveAndFlush(equipment);
        try {
            homeAssistantClient.clearNotification(HomeAssistantClient.INFUSION_SET_TAG);
        } catch (RuntimeException e) {
            log.warn("Nie udało się usunąć powiadomienia o wymianie zestawu infuzyjnego: {}", e.getMessage());
        }
    }

    /** An "Insulin Change" goes to Nightscout first (AndroidAPS zeroes its insulin age); then the timer starts again. */
    public void resetReservoirUsageTime() {
        nightscoutWriteClient.addTherapyEvent(INSULIN_CHANGE);
        Equipment equipment = getEquipment();
        equipment.setReservoirLastChangeTimestamp(System.currentTimeMillis());
        equipmentRepository.saveAndFlush(equipment);
    }

    /** New CGM sensor: a Nightscout note, then the sensor timer starts again. */
    public EquipmentUsageTime newSensor() {
        return resetSensor(NEW_SENSOR_NOTE, equipment -> {
            equipment.setSensorInsertedTimestamp(equipment.getSensorLastChangeTimestamp());
            equipment.setSensorRestartedTimestamp(null);
        });
    }

    /**
     * Restarted CGM sensor: a Nightscout note naming the model, the sensor timer starts again, then a Todoist task to
     * replace the sensor in 7 days. The restart stands when the task fails; the reply carries a warning instead.
     */
    public EquipmentUsageTime restartSensor() {
        EquipmentUsageTime time = resetSensor(SENSOR_RESTART_NOTE.formatted(equipmentProperties.getSensorName()),
                                              equipment -> equipment.setSensorRestartedTimestamp(
                                                      equipment.getSensorLastChangeTimestamp()));
        try {
            todoistClient.createTask(SENSOR_REPLACEMENT_TASK);
        } catch (RuntimeException e) {
            log.warn("Sensor restarted, but the Todoist task failed: {}", e.getMessage());
            time.setWarning(TODOIST_FAILED + e.getMessage());
        }
        return time;
    }

    /** The note goes first: when Nightscout rejects it, the timer is left as it was. */
    private EquipmentUsageTime resetSensor(String note, Consumer<Equipment> stage) {
        nightscoutWriteClient.addNote(note);
        Equipment equipment = getEquipment();
        equipment.setSensorLastChangeTimestamp(System.currentTimeMillis());
        stage.accept(equipment);
        equipmentRepository.saveAndFlush(equipment);
        return getEquipmentUsageTime();
    }

    public void addProfileNote(String note) {
        if (note == null || note.isBlank()) {
            throw new IllegalArgumentException("Pusta notatka");
        }
        ProfileNote profileNote = new ProfileNote();
        profileNote.setNote(note);
        profileNote.setProfile(new ProfileEntity(profileCache.getProfile()));
        profileNoteRepository.save(profileNote);
    }

    public InitData getInitData() {
        InitData initData = new InitData();
        try {
            initData.getDayStatistics()
                    .addAll(dayStatisticsService.lastDays());
        } catch (RuntimeException e) {
            log.warn("Statystyki dni: nie udało się odczytać Nightscout: {}", e.getMessage());
            initData.setStatisticsError("Nie udało się pobrać posiłków z Nightscout: " + e.getMessage());
        }
        fillProfileNotes(initData.getProfileNotes());
        return initData;
    }

    private void fillProfileNotes(List<ProfileNote> profileNotes) {
        List<ProfileNote> fetchedProfileNotes = profileNoteRepository.findAll();
        Collections.reverse(fetchedProfileNotes);
        profileNotes.addAll(fetchedProfileNotes.stream()
                                               .limit(100)
                                               .toList());
    }

}
