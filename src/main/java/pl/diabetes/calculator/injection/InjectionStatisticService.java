package pl.diabetes.calculator.injection;

import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class InjectionStatisticService {

    /** Sets worn shorter than this get no average (too few readings to say anything). */
    private static final int MIN_HOURS_FOR_AVERAGE = 12;
    /** History covers only insertions of the last this many months; older glucose levels say little about a site. */
    static final int HISTORY_MONTHS = 36;

    private final InjectionRepository injectionRepository;
    private final NightscoutReadClient nightscoutReadClient;

    /** One row per site used in the last {@link #HISTORY_MONTHS} months, ordered by area and then index. */
    public List<InjectionResponse> getInjectionHistory() {
        return getInjectionHistory(injectionRepository.findAll(), LocalDateTime.now());
    }

    List<InjectionResponse> getInjectionHistory(List<Injection> all, LocalDateTime now) {
        record Site(Area area, int index) {
        }
        LocalDateTime since = now.minusMonths(HISTORY_MONTHS);
        Map<Site, List<Injection>> bySite = all.stream()
                                               .filter(injection -> injection.getArea() != null)
                                               .filter(injection -> injection.getDate() != null
                                                                    && !injection.getDate()
                                                                                 .isBefore(since))
                                               .collect(Collectors.groupingBy(
                                                       injection -> new Site(injection.getArea(),
                                                                             injection.getIndex()),
                                                       () -> new TreeMap<>(Comparator.comparing(Site::area)
                                                                                     .thenComparingInt(Site::index)),
                                                       Collectors.toList()));
        List<InjectionResponse> rows = new ArrayList<>();
        bySite.forEach((site, group) -> rows.add(toRow(site.area(), site.index(), group, now)));
        return rows;
    }

    private InjectionResponse toRow(Area area, int index, List<Injection> group, LocalDateTime now) {
        List<Injection> sets = group.stream()
                                    .filter(injection -> injection.getInjectionType() != InjectionType.SENSOR)
                                    .toList();
        InjectionResponse row = new InjectionResponse();
        row.setArea(area);
        row.setIndex(index);
        row.setRecordCount(sets.size());
        row.setSensorCount(group.size() - sets.size());
        row.setAvgGlucose(average(sets.stream()
                                      .map(Injection::getAvgGlucose)
                                      .toList()));
        // problems of infusion sets and sensors
        Map<String, Long> counted = group.stream()
                                         .map(InjectionSelector::problemDescription)
                                        .filter(Objects::nonNull)
                                        .collect(Collectors.groupingBy(label -> label,
                                                                       TreeMap::new,
                                                                       Collectors.counting()));
        row.setProblems(counted.entrySet()
                               .stream()
                               .map(entry -> "%s x %s".formatted(entry.getValue(), entry.getKey()))
                               .toList());
        row.setLastUsed(group.stream()
                             .map(Injection::getDate)
                             .filter(Objects::nonNull)
                             .max(Comparator.naturalOrder())
                             .orElse(null));
        group.stream()
             .filter(injection -> injection.getDate() != null)
             .max(Comparator.comparing(InjectionSelector::blockedUntil))
             .filter(blocking -> InjectionSelector.blockedUntil(blocking)
                                                  .isAfter(now))
             .ifPresent(blocking -> {
                 row.setBlockedUntil(InjectionSelector.blockedUntil(blocking));
                 row.setBlockReason(InjectionSelector.blockReason(blocking));
             });
        return row;
    }

    /**
     * Closes the latest infusion set (sensors are skipped): stores its average glucose over its whole wear time (up to
     * now, when the next one goes in).
     */
    public void setAverageGlucoseOfLastInfusionSet() {
        Injection injection = injectionRepository.findAllByOrderByDateDesc()
                                                 .stream()
                                                 .filter(el -> el.getInjectionType() != InjectionType.SENSOR)
                                                 .findFirst()
                                                 .orElse(null);
        if (injection == null) {
            return;
        }
        LocalDateTime startDate = injection.getDate();
        LocalDateTime endDate = LocalDateTime.now();
        if (startDate.plusHours(MIN_HOURS_FOR_AVERAGE)
                     .isAfter(endDate)) {
            return;
        }
        injection.setAvgGlucose(getAverageGlucose(startDate, endDate));
        injectionRepository.save(injection);
    }

    private Integer getAverageGlucose(LocalDateTime startDate, LocalDateTime endDate) {
        ZoneId zone = ZoneId.systemDefault();
        return average(nightscoutReadClient.getEntries(startDate.atZone(zone).toInstant(),
                                                       endDate.atZone(zone).toInstant())
                                           .stream()
                                           .map(GlucoseEntry::getSgv)
                                           .toList());
    }

    private static Integer average(List<Integer> values) {
        OptionalDouble optionalDouble = values.stream()
                                              .filter(Objects::nonNull)
                                              .mapToInt(Integer::intValue)
                                              .average();
        if (optionalDouble.isPresent()) {
            return Math.toIntExact(Math.round(optionalDouble.getAsDouble()));
        }
        return null;
    }
}
