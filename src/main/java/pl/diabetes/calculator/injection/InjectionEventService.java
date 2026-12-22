package pl.diabetes.calculator.injection;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class InjectionEventService implements InjectionEvents {

    private final InjectionRepository injectionRepository;

    public List<InjectionEventResponse> getInjectionEvents(int days) {
        return injectionRepository.findAllByDateAfterOrderByDateAsc(LocalDateTime.now()
                                                                                  .minusDays(days))
                                  .stream()
                                  .map(InjectionEventResponse::of)
                                  .toList();
    }

    @Override
    public List<InjectionEvent> getEvents(int days) {
        return getInjectionEvents(days).stream()
                                       .map(e -> new InjectionEvent(e.date(), name(e.area()), e.index(),
                                                                    name(e.injectionType()), name(e.problem())))
                                       .toList();
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
