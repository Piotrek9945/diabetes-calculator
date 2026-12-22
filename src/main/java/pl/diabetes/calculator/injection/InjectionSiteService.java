package pl.diabetes.calculator.injection;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Draws a free site and records insertions. Nothing is saved automatically: an infusion set is saved by
 * {@link #addInfusionSet}, a sensor by {@link #addSensorToRecentLocation} (called by Home Assistant after the sensor
 * webhook, within {@link #ADD_SENSOR_MAX_DELAY_IN_HOURS} of the draw).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InjectionSiteService {

    /** How long a drawn location can still be used by {@code PATCH /} (sensor added through Home Assistant). */
    static final int ADD_SENSOR_MAX_DELAY_IN_HOURS = 1;

    static volatile RecentlySuggestedLocation RECENTLY_SUGGESTED_LOCATION = null;
    private static final Random RANDOM = new Random();
    /** The longest free-text block the owner may set (10 years). */
    static final int MAX_BLOCK_DAYS = 3650;

    private final InjectionRepository injectionRepository;
    private final InjectionStatisticService statisticService;
    private final BlockedIndexService blockedIndexService;

    /**
     * Marks the latest insertion of the problem's {@link InfusionSetProblem#getTarget() target} (infusion set or
     * sensor) with the problem; false when there is none. Replaces the problem it had.
     */
    public boolean addInfusionSetProblem(InfusionSetProblem problem) {
        if (problem.getTarget() == null) {
            throw new IllegalArgumentException("To nie jest problem: " + problem);
        }
        return mark(problem.getTarget(), problem, null, null);
    }

    /**
     * Marks the latest insertion of the type with a free-text problem that blocks the site for {@code blockDays}
     * (null or 0: no block beyond the normal one); false when there is none.
     */
    public boolean addCustomProblem(InjectionType target, String text, Integer blockDays) {
        if (target == null) {
            throw new IllegalArgumentException("Brak typu wkłucia (INFUSION_SET lub SENSOR)");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Opis problemu nie może być pusty");
        }
        if (blockDays != null && (blockDays < 0 || blockDays > MAX_BLOCK_DAYS)) {
            throw new IllegalArgumentException("Liczba dni blokady musi być od 0 do " + MAX_BLOCK_DAYS);
        }
        return mark(target, InfusionSetProblem.CUSTOM, text.trim(), blockDays == null ? 0 : blockDays);
    }

    private boolean mark(InjectionType target, InfusionSetProblem problem, String text, Integer blockDays) {
        Optional<Injection> recent = getRecent(target);
        if (recent.isEmpty()) {
            return false;
        }
        Injection injection = recent.get();
        injection.setProblem(problem);
        injection.setProblemText(text);
        injection.setProblemBlockDays(blockDays);
        injectionRepository.save(injection);
        return true;
    }

    /** What is marked on the latest infusion set and the latest sensor (null: no problem). */
    public CurrentProblemsResponse getCurrentProblems() {
        return new CurrentProblemsResponse(getRecent(InjectionType.INFUSION_SET).map(InjectionSelector::problemDescription)
                                                                                .orElse(null),
                                           getRecent(InjectionType.SENSOR).map(InjectionSelector::problemDescription)
                                                                          .orElse(null));
    }

    /** Problems of every insertion at one site, newest first. */
    public List<SiteProblemResponse> getSiteProblems(Area area, int index) {
        return injectionRepository.findAllByOrderByDateDesc()
                                  .stream()
                                  .filter(injection -> injection.getArea() == area && injection.getIndex() == index)
                                  .filter(injection -> InjectionSelector.problemDescription(injection) != null)
                                  .map(SiteProblemResponse::of)
                                  .toList();
    }

    /** Clears the problem of one insertion; its block falls back to the normal period. False when it does not exist. */
    public boolean removeProblem(UUID injectionId) {
        Optional<Injection> found = injectionRepository.findById(injectionId);
        if (found.isEmpty()) {
            return false;
        }
        Injection injection = found.get();
        injection.setProblem(InfusionSetProblem.NORMALLY_USED);
        injection.setProblemText(null);
        injection.setProblemBlockDays(null);
        injectionRepository.save(injection);
        return true;
    }

    private Optional<Injection> getRecent(InjectionType type) {
        return injectionRepository.findAllByOrderByDateDesc()
                                  .stream()
                                  .filter(injection -> injection.getInjectionType() == type)
                                  .findFirst();
    }

    /** A random free site of the area, or empty when every site is still blocked. */
    public Optional<Integer> determineLocation(Area area) {
        Set<Integer> goodLocations = getGoodLocations(area);
        if (goodLocations.isEmpty()) {
            return Optional.empty();
        }
        Integer index = getRandomIndex(goodLocations);
        RECENTLY_SUGGESTED_LOCATION = new RecentlySuggestedLocation(area, index, LocalDateTime.now());
        return Optional.of(index);
    }

    Set<Integer> getGoodLocations(Area area) {
        List<Integer> injections = injectionRepository.findAll()
                                                      .stream()
                                                      .filter(injection -> injection.getArea() == area)
                                                      .filter(injection -> !InjectionSelector.isTooOld(injection))
                                                      .map(Injection::getIndex)
                                                      .toList();

        return InjectionSelector.getAvailableIndexes(blockedIndexService.getBlocked(area))
                                .stream()
                                .filter(index -> !injections.contains(index))
                                .collect(Collectors.toSet());
    }

    /**
     * Saves a new infusion set at the given site, now. First closes the previous infusion set: its average glucose is
     * computed up to this moment.
     */
    public Injection addInfusionSet(Area area, int index) {
        if (!InjectionSelector.getAvailableIndexes(blockedIndexService.getBlocked(area))
                              .contains(index)) {
            throw new IllegalArgumentException("Nieznane miejsce wkłucia: " + index);
        }
        try {
            statisticService.setAverageGlucoseOfLastInfusionSet();
        } catch (RuntimeException e) {
            log.warn("Could not compute the average glucose of the previous infusion set: {}", e.getMessage());
        }
        Injection injection = new Injection(new RecentlySuggestedLocation(area, index, LocalDateTime.now()));
        Injection saved = injectionRepository.saveAndFlush(injection);
        RECENTLY_SUGGESTED_LOCATION = null;
        return saved;
    }

    /** Saves a sensor at the site drawn less than an hour ago. Does nothing when there is no such draw. */
    public boolean addSensorToRecentLocation() {
        RecentlySuggestedLocation location = RECENTLY_SUGGESTED_LOCATION;
        if (location == null || TimeUtil.isAfterDelay(location.dateTime(), InjectionSiteService.ADD_SENSOR_MAX_DELAY_IN_HOURS)) {
            return false;
        }
        injectionRepository.save(new Injection(location, InjectionType.SENSOR));
        RECENTLY_SUGGESTED_LOCATION = null;
        return true;
    }

    private Integer getRandomIndex(Collection<Integer> indexes) {
        return indexes.stream()
                      .skip(RANDOM.nextInt(indexes.size()))
                      .findFirst()
                      .orElseThrow();
    }
}
