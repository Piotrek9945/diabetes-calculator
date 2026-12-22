package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pl.diabetes.calculator.model.entity.FoodUnit;
import pl.diabetes.calculator.service.FoodUnitService;
import pl.diabetes.calculator.service.FoodUnitService.UnitInUseException;

import java.util.List;

/**
 * The units of the food DB (docs §8.4), managed in the phone app ("Statystyki" → "Inne" → "Zarządzaj jednostkami
 * posiłków"). Errors are Polish plain text (400); deleting a unit used by foods is 409 with their names.
 */
@RestController
@RequestMapping("/food-unit")
@RequiredArgsConstructor
public class FoodUnitController {

    private static final MediaType TEXT = MediaType.parseMediaType("text/plain;charset=UTF-8");

    private final FoodUnitService service;

    public record UnitRequest(String name, String plural, List<String> forms) {
    }

    public record UnitResponse(String name, String plural, List<String> forms, long foodCount) {
        static UnitResponse of(FoodUnit unit, long foodCount) {
            return new UnitResponse(unit.getName(), unit.getPlural(), List.copyOf(unit.getForms()), foodCount);
        }
    }

    public record UnitInUseResponse(String message, List<String> foods) {
    }

    @GetMapping
    public List<UnitResponse> list() {
        return service.list()
                      .stream()
                      .map(u -> UnitResponse.of(u.unit(), u.foodCount()))
                      .toList();
    }

    @PostMapping
    public ResponseEntity<?> add(@RequestBody(required = false) UnitRequest request) {
        if (request == null) {
            return badRequest("Podaj nazwę jednostki");
        }
        try {
            FoodUnit unit = service.add(request.name(), request.plural(), request.forms());
            return ResponseEntity.status(HttpStatus.CREATED)
                                 .body(UnitResponse.of(unit, 0));
        } catch (IllegalArgumentException e) {
            return badRequest(e.getMessage());
        }
    }

    @PutMapping("/{name}")
    public ResponseEntity<?> update(@PathVariable String name, @RequestBody(required = false) UnitRequest request) {
        if (request == null) {
            return badRequest("Podaj nazwę jednostki");
        }
        try {
            return service.update(name, request.name(), request.plural(), request.forms())
                          .<ResponseEntity<?>>map(unit -> ResponseEntity.ok(UnitResponse.of(unit, count(unit))))
                          .orElse(ResponseEntity.notFound()
                                                .build());
        } catch (IllegalArgumentException e) {
            return badRequest(e.getMessage());
        }
    }

    @DeleteMapping("/{name}")
    public ResponseEntity<?> delete(@PathVariable String name) {
        try {
            return service.delete(name) ? ResponseEntity.noContent()
                                                        .build() : ResponseEntity.notFound()
                                                                                 .build();
        } catch (UnitInUseException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                                 .body(new UnitInUseResponse(e.getMessage(), e.getFoods()));
        }
    }

    private long count(FoodUnit unit) {
        return service.list()
                      .stream()
                      .filter(u -> u.unit()
                                    .getName()
                                    .equals(unit.getName()))
                      .mapToLong(FoodUnitService.UnitWithCount::foodCount)
                      .findFirst()
                      .orElse(0);
    }

    private static ResponseEntity<String> badRequest(String message) {
        return ResponseEntity.badRequest()
                             .contentType(TEXT)
                             .body(message);
    }
}
