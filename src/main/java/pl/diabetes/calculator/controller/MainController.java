package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pl.diabetes.calculator.model.response.EquipmentUsageTime;
import pl.diabetes.calculator.model.response.InitData;
import pl.diabetes.calculator.service.MainService;

@RestController
@RequestMapping("/")
@RequiredArgsConstructor
@Slf4j
public class MainController {

    private final MainService mainService;

    @GetMapping("/init")
    public ResponseEntity<InitData> getInitData() {
        return ResponseEntity.ok(mainService.getInitData());
    }

    /** Note in the path; a note with "/" cannot be sent this way (the web UI uses {@code POST /profile}). */
    @PostMapping("/profile/{note}")
    public ResponseEntity<Void> addProfileNote(@PathVariable String note) {
        return addNote(note);
    }

    /** Note as the plain-text request body: any characters, including "/" and "?". */
    @PostMapping("/profile")
    public ResponseEntity<Void> addProfileNoteFromBody(@RequestBody(required = false) String note) {
        return addNote(note);
    }

    private ResponseEntity<Void> addNote(String note) {
        if (note == null || note.isBlank()) {
            return ResponseEntity.badRequest()
                                 .build();
        }
        mainService.addProfileNote(note.trim());
        return ResponseEntity.ok()
                             .build();
    }

    @GetMapping("/equipment")
    public ResponseEntity<EquipmentUsageTime> getEquipmentUsageTime() {
        return ResponseEntity.ok(mainService.getEquipmentUsageTime());
    }

    @GetMapping("/equipment/reservoir")
    public ResponseEntity<Integer> getInsulinInReservoir() {
        return ResponseEntity.ok(mainService.getInsulinInReservoir());
    }

    @PutMapping("/equipment/reservoir/reset")
    public void resetReservoirUsageTime() {
        mainService.resetReservoirUsageTime();
    }

    @PutMapping("/equipment/cannula/reset")
    public void resetCannulaUsageTime() {
        mainService.resetCannulaUsageTime();
    }

    /** New CGM sensor: Nightscout note "Założono nowy sensor CGM" and the sensor timer restarts. */
    @PutMapping("/equipment/sensor/new")
    public ResponseEntity<?> newSensor() {
        return sensorChange(true);
    }

    /** Restarted CGM sensor: Nightscout note "Zrestartowano sensor <model>" and the sensor timer restarts. */
    @PutMapping("/equipment/sensor/restart")
    public ResponseEntity<?> restartSensor() {
        return sensorChange(false);
    }

    /**
     * Unlike the rest of the API, a failure here is a real HTTP error (502): the web UI hides the restart button only
     * after a success, so it must be able to tell the two apart.
     */
    private ResponseEntity<?> sensorChange(boolean newSensor) {
        try {
            return ResponseEntity.ok(newSensor ? mainService.newSensor() : mainService.restartSensor());
        } catch (RuntimeException e) {
            log.error("Sensor change failed", e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                                 .contentType(MediaType.TEXT_PLAIN)
                                 .body(e.getMessage());
        }
    }
}