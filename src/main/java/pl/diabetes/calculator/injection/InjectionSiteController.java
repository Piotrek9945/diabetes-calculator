package pl.diabetes.calculator.injection;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/injection-site")
@RequiredArgsConstructor
@Slf4j
public class InjectionSiteController {

    private final InjectionSiteService injectionSiteService;
    private final InjectionStatisticService statisticService;
    private final InjectionEventService injectionEventService;
    private final BlockedIndexService blockedIndexService;

    @GetMapping("/{area}")
    public ResponseEntity<IndexResponse> getLocation(@PathVariable("area") String area) {
        log.info("getLocation, area: {}", area);
        Optional<Integer> location = injectionSiteService.determineLocation(Area.getEnum(area));
        if (location.isPresent()) {
            return ResponseEntity.ok(new IndexResponse(location.get()));
        }
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                             .build();
    }

    /** Called by Home Assistant after a sensor change: saves a sensor at the site drawn in the last hour. */
    @PatchMapping({"", "/"})
    public ResponseEntity<Void> addSensorToRecentLocation() {
        boolean added = injectionSiteService.addSensorToRecentLocation();
        log.info("addSensorToRecentLocation, added: {}", added);
        return ResponseEntity.status(HttpStatus.CREATED)
                             .build();
    }

    /** Saves a new infusion set at the given site (the "DODAJ WKŁUCIE" button). */
    @PostMapping("/infusion-set")
    public ResponseEntity<InjectionEventResponse> addInfusionSet(@RequestParam("area") String area,
                                                                 @RequestParam("index") int index) {
        log.info("addInfusionSet, area: {}, index: {}", area, index);
        Injection saved = injectionSiteService.addInfusionSet(Area.getEnum(area), index);
        return ResponseEntity.status(HttpStatus.CREATED)
                             .body(InjectionEventResponse.of(saved));
    }

    @PatchMapping("/{problem}")
    public ResponseEntity<Void> addInfusionSetProblem(@PathVariable("problem") String problem) {
        log.info("addInfusionSetProblem, problem: {}", problem);
        if (!injectionSiteService.addInfusionSetProblem(InfusionSetProblem.getEnum(problem))) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                                 .build();
        }
        return ResponseEntity.status(HttpStatus.OK)
                             .build();
    }

    /** Free-text problem (with optional block days) on the latest infusion set or sensor. */
    @PostMapping("/problem")
    public ResponseEntity<Void> addCustomProblem(@RequestBody ProblemRequest request) {
        log.info("addCustomProblem, target: {}, blockDays: {}", request.target(), request.blockDays());
        if (!injectionSiteService.addCustomProblem(request.target(), request.text(), request.blockDays())) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                                 .build();
        }
        return ResponseEntity.ok()
                             .build();
    }

    /** The ready-made problems with their block days. */
    @GetMapping("/problem-templates")
    public ResponseEntity<List<ProblemTemplateResponse>> getProblemTemplates() {
        return ResponseEntity.ok(Arrays.stream(InfusionSetProblem.values())
                                       .filter(problem -> problem.getTarget() != null)
                                       .map(ProblemTemplateResponse::of)
                                       .toList());
    }

    /** Problem of the latest infusion set and of the latest sensor. */
    @GetMapping("/current-problems")
    public ResponseEntity<CurrentProblemsResponse> getCurrentProblems() {
        return ResponseEntity.ok(injectionSiteService.getCurrentProblems());
    }

    /** Problems of all insertions at one site (history editing). */
    @GetMapping("/history/{area}/{index}/problems")
    public ResponseEntity<List<SiteProblemResponse>> getSiteProblems(@PathVariable("area") String area,
                                                                     @PathVariable("index") int index) {
        return ResponseEntity.ok(injectionSiteService.getSiteProblems(Area.getEnum(area), index));
    }

    /** Removes the problem of one insertion; a block caused only by it goes away with it. */
    @DeleteMapping("/injections/{id}/problem")
    public ResponseEntity<Void> removeProblem(@PathVariable("id") UUID id) {
        log.info("removeProblem, injection: {}", id);
        if (!injectionSiteService.removeProblem(id)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                                 .build();
        }
        return ResponseEntity.ok()
                             .build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest()
                             .body(e.getMessage());
    }

    /** A failure must not reach the app as success: the global advice answers 200 to every RuntimeException. */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<String> failure(RuntimeException e) {
        log.error("Request failed", e);
        return ResponseEntity.status(e instanceof MethodArgumentTypeMismatchException ? HttpStatus.BAD_REQUEST
                                                                                     : HttpStatus.INTERNAL_SERVER_ERROR)
                             .body(e.getMessage());
    }

    @GetMapping("/history")
    public ResponseEntity<List<InjectionResponse>> getInjectionHistory() {
        log.info("getInjectionHistory");
        return ResponseEntity.ok(statisticService.getInjectionHistory());
    }

    /**
     * Every infusion set and sensor insertion of the last {@code days} days, oldest first. Read by the weekly glucose
     * report (site age, area and problems as factors).
     */
    @GetMapping("/events")
    public ResponseEntity<List<InjectionEventResponse>> getInjectionEvents(@RequestParam(name = "days",
                                                                                         defaultValue = "90") int days) {
        log.info("getInjectionEvents, days: {}", days);
        return ResponseEntity.ok(injectionEventService.getInjectionEvents(days));
    }

    /** Site indexes excluded from drawing, per area, and the range of existing indexes. */
    @GetMapping("/blocked-indexes")
    public ResponseEntity<BlockedIndexesResponse> getBlockedIndexes() {
        return ResponseEntity.ok(blockedIndexService.get());
    }

    @PutMapping("/blocked-indexes/{area}/{index}")
    public ResponseEntity<BlockedIndexesResponse> blockIndex(@PathVariable("area") String area,
                                                             @PathVariable("index") int index) {
        log.info("blockIndex, area: {}, index: {}", area, index);
        return ResponseEntity.ok(blockedIndexService.block(Area.getEnum(area), index));
    }

    @DeleteMapping("/blocked-indexes/{area}/{index}")
    public ResponseEntity<BlockedIndexesResponse> unblockIndex(@PathVariable("area") String area,
                                                               @PathVariable("index") int index) {
        log.info("unblockIndex, area: {}, index: {}", area, index);
        return ResponseEntity.ok(blockedIndexService.unblock(Area.getEnum(area), index));
    }
}
