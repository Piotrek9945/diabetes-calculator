package pl.diabetes.calculator.report;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import pl.diabetes.calculator.injection.InjectionEvents;

import java.io.IOException;
import java.net.URI;

/** For the manual live tests: insertions read over HTTP, e.g. {@code <host>/diabetes-calculator/injection-site}. */
final class LiveInjectionEvents {

    static InjectionEvents from(String baseUrl) {
        return days -> {
            if (baseUrl == null || baseUrl.isBlank()) {
                throw new IllegalStateException("LOCALIZATOR_URL nie jest ustawiony");
            }
            try {
                return new ObjectMapper().registerModule(new JavaTimeModule())
                                         .readValue(URI.create(baseUrl + "/events?days=" + days).toURL(),
                                                    new TypeReference<>() {
                                                    });
            } catch (IOException e) {
                throw new IllegalStateException("Lokalizator wkłuć niedostępny: " + e.getMessage(), e);
            }
        };
    }
}
