package pl.diabetes.calculator.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.client.HomeAssistantTodoistClient;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.config.EquipmentProperties;
import pl.diabetes.calculator.model.entity.Equipment;
import pl.diabetes.calculator.model.response.EquipmentUsageTime;
import pl.diabetes.calculator.repository.EquipmentRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MainServiceSensorTest {

    private final EquipmentRepository repository = mock(EquipmentRepository.class);
    private final NightscoutWriteClient writeClient = mock(NightscoutWriteClient.class);
    private final HomeAssistantTodoistClient todoistClient = mock(HomeAssistantTodoistClient.class);
    private final HomeAssistantClient homeAssistantClient = mock(HomeAssistantClient.class);
    private final EquipmentProperties properties = new EquipmentProperties();
    private final Equipment equipment = new Equipment();
    private MainService service;

    @BeforeEach
    void setUp() {
        properties.setSensorName("Dexcom G6");
        when(repository.findAll()).thenReturn(List.of(equipment));
        service = new MainService(null, null, null, repository, null, writeClient, properties, todoistClient, homeAssistantClient);
    }

    @Test
    void restartCreatesTheReplacementTaskAfterTheTimer() {
        EquipmentUsageTime time = service.restartSensor();

        InOrder order = inOrder(writeClient, repository, todoistClient);
        order.verify(writeClient)
             .addNote(any());
        order.verify(repository)
             .saveAndFlush(equipment);
        order.verify(todoistClient)
             .createTask(MainService.SENSOR_REPLACEMENT_TASK);
        assertThat(time.getWarning()).isNull();
        assertThat(MainService.SENSOR_REPLACEMENT_TASK.serviceData()).containsEntry("project", "Zadania")
                                                                    .containsEntry("priority", 4)
                                                                    .containsEntry("due_date_string",
                                                                                   "in 7 days at 10:00");
    }

    @Test
    void restartStandsWhenTheTaskFails() {
        doThrow(new IllegalStateException("Home Assistant HTTP 500")).when(todoistClient)
                                                                     .createTask(any());

        EquipmentUsageTime time = service.restartSensor();

        assertThat(equipment.getSensorLastChangeTimestamp()).isNotNull();
        assertThat(time.getWarning()).isEqualTo("Nie udało się dodać zadania w Todoist: Home Assistant HTTP 500");
    }

    @Test
    void resettingTheCannulaWithdrawsTheChangeNotification() {
        service.resetCannulaUsageTime();

        verify(repository).saveAndFlush(equipment);
        verify(homeAssistantClient).clearNotification("infusion_set");
    }

    @Test
    void cannulaResetSendsSiteChangeToNightscoutFirst() {
        service.resetCannulaUsageTime();

        InOrder order = inOrder(writeClient, repository);
        order.verify(writeClient)
             .addTherapyEvent("Site Change");
        order.verify(repository)
             .saveAndFlush(equipment);
    }

    @Test
    void reservoirResetSendsInsulinChangeToNightscoutFirst() {
        service.resetReservoirUsageTime();

        InOrder order = inOrder(writeClient, repository);
        order.verify(writeClient)
             .addTherapyEvent("Insulin Change");
        order.verify(repository)
             .saveAndFlush(equipment);
    }

    @Test
    void resetsLeaveTheTimersWhenNightscoutRejectsTheEvent() {
        doThrow(new IllegalStateException("HTTP 500")).when(writeClient)
                                                      .addTherapyEvent(any());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.resetCannulaUsageTime())
                                       .isInstanceOf(IllegalStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.resetReservoirUsageTime())
                                       .isInstanceOf(IllegalStateException.class);

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void usageTimeCarriesThePrimeBolusFromTheProperties() {
        properties.setCannulaPrimeBolusUnits(1.5);

        assertThat(service.getEquipmentUsageTime()
                          .getCannulaPrimeBolusUnits()).isEqualTo(1.5);
    }

    @Test
    void cannulaResetStandsWhenWithdrawingTheNotificationFails() {
        doThrow(new RuntimeException("HA down")).when(homeAssistantClient)
                                                .clearNotification(any());

        service.resetCannulaUsageTime();

        assertThat(equipment.getCannulaLastChangeTimestamp()).isPositive();
    }

    @Test
    void newSensorCreatesNoTask() {
        service.newSensor();

        verify(todoistClient, never()).createTask(any());
    }

    @Test
    void noTaskWhenNightscoutRejectsTheRestart() {
        doThrow(new IllegalStateException("HTTP 500")).when(writeClient)
                                                      .addNote(any());

        assertThatThrownBy(() -> service.restartSensor()).isInstanceOf(IllegalStateException.class);

        verify(todoistClient, never()).createTask(any());
    }

    @Test
    void sensorTimeIsNullUntilTheFirstSensor() {
        EquipmentUsageTime time = service.getEquipmentUsageTime();

        assertThat(time.getSensorUsageTimeInMillis()).isNull();
        assertThat(time.getSensorName()).isEqualTo("Dexcom G6");
    }

    @Test
    void newSensorAddsNoteThenResetsTimer() {
        EquipmentUsageTime time = service.newSensor();

        InOrder order = inOrder(writeClient, repository);
        order.verify(writeClient)
             .addNote("Założono nowy sensor CGM");
        order.verify(repository)
             .saveAndFlush(equipment);
        assertThat(equipment.getSensorLastChangeTimestamp()).isNotNull();
        assertThat(time.getSensorUsageTimeInMillis()).isBetween(0L, 5_000L);
    }

    @Test
    void restartNamesTheConfiguredSensor() {
        properties.setSensorName("Libre 3");

        service.restartSensor();

        verify(writeClient).addNote("Zrestartowano sensor Libre 3");
    }

    @Test
    void timerIsKeptWhenNightscoutRejectsTheNote() {
        equipment.setSensorLastChangeTimestamp(123L);
        doThrow(new IllegalStateException("HTTP 500")).when(writeClient)
                                                      .addNote(any());

        assertThatThrownBy(() -> service.restartSensor()).isInstanceOf(IllegalStateException.class);

        assertThat(equipment.getSensorLastChangeTimestamp()).isEqualTo(123L);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void newSensorRecordsInsertionAndClearsRestart() {
        equipment.setSensorRestartedTimestamp(1L);

        EquipmentUsageTime time = service.newSensor();

        assertThat(equipment.getSensorInsertedTimestamp()).isEqualTo(equipment.getSensorLastChangeTimestamp());
        assertThat(equipment.getSensorRestartedTimestamp()).isNull();
        assertThat(time.getSensorInsertedAgoInMillis()).isBetween(0L, 5_000L);
        assertThat(time.getSensorRestartedAgoInMillis()).isNull();
    }

    @Test
    void restartKeepsInsertionAndRecordsRestart() {
        equipment.setSensorInsertedTimestamp(1_000L);

        EquipmentUsageTime time = service.restartSensor();

        assertThat(equipment.getSensorInsertedTimestamp()).isEqualTo(1_000L);
        assertThat(equipment.getSensorRestartedTimestamp()).isEqualTo(equipment.getSensorLastChangeTimestamp());
        assertThat(time.getSensorRestartedAgoInMillis()).isBetween(0L, 5_000L);
        assertThat(time.getSensorInsertedAgoInMillis()).isGreaterThan(5_000L);
    }

    @Test
    void stageTimesAreNullForAnUnknownInsertion() {
        EquipmentUsageTime time = service.getEquipmentUsageTime();

        assertThat(time.getSensorInsertedAgoInMillis()).isNull();
        assertThat(time.getSensorRestartedAgoInMillis()).isNull();
    }
}
