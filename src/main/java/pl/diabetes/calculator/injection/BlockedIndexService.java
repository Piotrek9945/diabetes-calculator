package pl.diabetes.calculator.injection;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Site indexes excluded from drawing, per area, kept in the database. */
@Service
@RequiredArgsConstructor
public class BlockedIndexService {

    private final BlockedIndexRepository repository;

    public Set<Integer> getBlocked(Area area) {
        return repository.findAllByArea(area)
                         .stream()
                         .map(BlockedIndex::getSiteIndex)
                         .collect(Collectors.toSet());
    }

    public BlockedIndexesResponse get() {
        Map<Area, List<Integer>> blocked = new EnumMap<>(Area.class);
        for (Area area : Area.values()) {
            blocked.put(area, getBlocked(area).stream()
                                              .sorted()
                                              .toList());
        }
        return new BlockedIndexesResponse(InjectionSelector.MIN_INDEX, InjectionSelector.MAX_INDEX, blocked);
    }

    /** @throws IllegalArgumentException when no such site exists */
    public BlockedIndexesResponse block(Area area, int index) {
        check(index);
        if (!repository.existsByAreaAndSiteIndex(area, index)) {
            repository.save(new BlockedIndex(area, index));
        }
        return get();
    }

    public BlockedIndexesResponse unblock(Area area, int index) {
        check(index);
        repository.deleteByAreaAndSiteIndex(area, index);
        return get();
    }

    private static void check(int index) {
        if (index < InjectionSelector.MIN_INDEX || index > InjectionSelector.MAX_INDEX) {
            throw new IllegalArgumentException("Nieznane miejsce wkłucia: " + index);
        }
    }
}
