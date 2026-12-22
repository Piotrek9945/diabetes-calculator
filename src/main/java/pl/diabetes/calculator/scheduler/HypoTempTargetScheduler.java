package pl.diabetes.calculator.scheduler;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.config.HypoTempTargetProperties;
import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Starts the Hypo temporary target after an AndroidAPS Quick Wizard button such as "tabletka z glukozą 3 gramy".
 * AAPS 4.0 cannot do it itself: a Quick Wizard only stores carbs/bolus, its automations have no carbs trigger, and the
 * auto Hypo target (BG &lt; 72) exists only in the carbs dialog. AAPS uploads the button as a {@code Carb Correction}
 * whose notes are the button's name; this job writes a {@code Temporary Target} back to Nightscout, which AAPS imports
 * (preference "accept temp targets from NS").
 */
@Component
@Profile("prod")
@Slf4j
public class HypoTempTargetScheduler {

    static final String AAPS = "AAPS";
    /** The AAPS carbs dialog stores its own Hypo target a few ms before the carbs it goes with. */
    private static final Duration SAME_ENTRY_MARGIN = Duration.ofMinutes(1);

    private final NightscoutReadClient readClient;
    private final NightscoutWriteClient writeClient;
    private final HomeAssistantClient homeAssistant;
    private final HypoTempTargetProperties properties;
    private final Clock clock;

    /** {@code date} of the button whose failed target was already reported (one notification per button). */
    private Long reportedWriteFailure;
    private boolean reportedReadFailure;

    @Autowired
    public HypoTempTargetScheduler(NightscoutReadClient readClient, NightscoutWriteClient writeClient,
                                   HomeAssistantClient homeAssistant, HypoTempTargetProperties properties) {
        this(readClient, writeClient, homeAssistant, properties, Clock.systemDefaultZone());
    }

    HypoTempTargetScheduler(NightscoutReadClient readClient, NightscoutWriteClient writeClient,
                            HomeAssistantClient homeAssistant, HypoTempTargetProperties properties, Clock clock) {
        this.readClient = readClient;
        this.writeClient = writeClient;
        this.homeAssistant = homeAssistant;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${hypo-tt.poll-interval:PT30S}", initialDelayString = "PT1M")
    public void check() {
        if (!properties.isEnabled()) {
            return;
        }
        Instant now = clock.instant();
        Instant since = now.minus(properties.getLookback());
        List<Treatment> treatments;
        try {
            treatments = readClient.getTreatments(since.minus(SAME_ENTRY_MARGIN), now);
            reportedReadFailure = false;
        } catch (RuntimeException e) {
            log.error("Hipo TT: nie udało się odczytać zabiegów z Nightscout", e);
            if (!reportedReadFailure) {
                reportedReadFailure = true;
                homeAssistant.sendNotification("Automatyczny Hipo TT nie działa: brak odczytu z Nightscout");
            }
            return;
        }
        Optional<Treatment> trigger = treatments.stream()
                                                .filter(t -> t.getDate() != null && t.getDate() >= since.toEpochMilli())
                                                .filter(this::isTriggerButton)
                                                .max(Comparator.comparing(Treatment::getDate));
        if (trigger.isEmpty() || hasTargetSince(treatments, trigger.get()
                                                                   .getDate() - SAME_ENTRY_MARGIN.toMillis())) {
            return;
        }
        start(trigger.get());
    }

    private void start(Treatment trigger) {
        try {
            writeClient.addTemporaryTarget(properties.getReason(), properties.getTargetMgdl(),
                                           properties.getDurationMinutes());
            log.info("Hipo TT {} mg/dl na {} min po \"{}\"", properties.getTargetMgdl(),
                     properties.getDurationMinutes(), trigger.getNotes());
        } catch (RuntimeException e) {
            log.error("Hipo TT: nie udało się zapisać celu tymczasowego po \"{}\"", trigger.getNotes(), e);
            if (!trigger.getDate()
                        .equals(reportedWriteFailure)) {
                reportedWriteFailure = trigger.getDate();
                homeAssistant.sendNotification("Nie udało się włączyć Hipo TT po \"%s\", ustaw go ręcznie".formatted(
                        trigger.getNotes()));
            }
        }
    }

    private boolean isTriggerButton(Treatment t) {
        if (!t.valid() || !AAPS.equals(t.getApp()) || t.getCarbs() == null || t.getCarbs() <= 0
                || !(t.is("Carb Correction") || t.is("Meal Bolus")) || t.getNotes() == null) {
            return false;
        }
        String notes = t.getNotes()
                        .toLowerCase(Locale.ROOT);
        return properties.getTriggerNotes()
                         .stream()
                         .anyMatch(name -> !name.isBlank() && notes.contains(name.toLowerCase(Locale.ROOT)));
    }

    private static boolean hasTargetSince(List<Treatment> treatments, long fromMillis) {
        return treatments.stream()
                         .anyMatch(t -> t.is("Temporary Target") && t.valid() && t.durationMillis() > 0
                                 && t.getDate() != null && t.getDate() >= fromMillis);
    }
}
