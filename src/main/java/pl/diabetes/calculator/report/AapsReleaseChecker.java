package pl.diabetes.calculator.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks whether AndroidAPS has a stable release newer than {@code report.aaps-version} (GitHub "latest release", which
 * skips pre-releases). Free, no AI. Any failure means "no news": the report goes on without the AAPS update section.
 */
@Component
@Slf4j
public class AapsReleaseChecker {

    /** Release notes of AndroidAPS (all versions) the agent reads when a newer version exists. */
    public static final String RELEASE_NOTES_URL = "https://androidaps.readthedocs.io/en/latest/Maintenance/ReleaseNotes.html";

    /** A stable AAPS release newer than the one the user runs. */
    public record Update(String current, String latest, String releaseUrl) {
    }

    private final OkHttpClient client = new OkHttpClient.Builder().callTimeout(Duration.ofSeconds(10))
                                                                  .build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final ReportProperties properties;

    public AapsReleaseChecker(ReportProperties properties) {
        this.properties = properties;
    }

    /** The newer release, or null when the user is up to date, the check is off or GitHub did not answer. */
    public Update check() {
        String url = properties.getAapsReleaseUrl();
        if (url == null || url.isBlank()) {
            return null;
        }
        try (Response response = client.newCall(new Request.Builder().url(url)
                                                                     .header("Accept", "application/vnd.github+json")
                                                                     .get()
                                                                     .build())
                                       .execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                log.warn("Sprawdzenie wersji AAPS: HTTP {}", response.code());
                return null;
            }
            JsonNode release = mapper.readTree(response.body()
                                                       .string());
            return update(properties.getAapsVersion(), release.path("tag_name")
                                                              .asText(""), release.path("html_url")
                                                                                  .asText(""));
        } catch (Exception e) {
            log.warn("Sprawdzenie wersji AAPS nie powiodło się: {}", e.toString());
            return null;
        }
    }

    static Update update(String current, String latestTag, String releaseUrl) {
        String latest = latestTag == null ? "" : latestTag.trim();
        if (latest.isEmpty() || !isNewer(current, latest)) {
            return null;
        }
        return new Update(current, latest, releaseUrl);
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+");

    /** True when {@code latest} has a higher number sequence than {@code current} (4.0.1 > 4.0.0, 4.1 > 4.0.9). */
    static boolean isNewer(String current, String latest) {
        int[] a = numbers(current);
        int[] b = numbers(latest);
        if (a.length == 0 || b.length == 0) {
            return false;
        }
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) {
                return y > x;
            }
        }
        return false;
    }

    private static int[] numbers(String version) {
        if (version == null) {
            return new int[0];
        }
        // only the leading numeric part: "4.0.1" or "v4.0.1", not a suffix such as "-rc1"
        String core = version.trim()
                             .replaceFirst("^[vV]", "")
                             .split("[^0-9.]", 2)[0];
        Matcher m = NUMBER.matcher(core);
        java.util.List<Integer> parts = new java.util.ArrayList<>();
        while (m.find()) {
            parts.add(Integer.parseInt(m.group()));
        }
        return parts.stream()
                    .mapToInt(Integer::intValue)
                    .toArray();
    }
}
