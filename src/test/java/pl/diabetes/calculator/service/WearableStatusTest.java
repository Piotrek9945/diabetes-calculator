package pl.diabetes.calculator.service;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.WearableHour;
import pl.diabetes.calculator.model.entity.WearableDaily;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WearableStatusTest {

    private static WearableDaily day(String date, List<WearableHour> hours) {
        WearableDaily w = new WearableDaily();
        w.setDate(LocalDate.parse(date));
        if (hours != null) {
            w.setHours(WearableHour.toJson(hours));
        }
        return w;
    }

    @Test
    void noRowsGivesNulls() {
        WearableStatus s = WearableStatus.of(List.of());
        assertThat(s.lastSync()).isNull();
        assertThat(s.lastHourlyStepsDate()).isNull();
    }

    @Test
    void lastSyncIsNewestPhoneSyncAndFallsBackToUpdatedAtForOldRows() {
        WearableDaily old = day("2026-12-01", null);
        old.setUpdatedAt(Instant.parse("2026-12-02T10:00:00Z"));
        assertThat(WearableStatus.of(List.of(old)).lastSync()).isEqualTo(Instant.parse("2026-12-02T10:00:00Z"));

        WearableDaily a = day("2026-12-19", null);
        a.setPhoneSyncedAt(Instant.parse("2026-12-20T08:00:00Z"));
        WearableDaily b = day("2026-12-20", null);
        b.setPhoneSyncedAt(Instant.parse("2026-12-21T08:00:00Z"));
        b.setUpdatedAt(Instant.parse("2026-12-25T08:00:00Z")); // e.g. a Home Assistant fill: not a phone sync
        assertThat(WearableStatus.of(List.of(a, b, old)).lastSync()).isEqualTo(Instant.parse("2026-12-21T08:00:00Z"));
    }

    @Test
    void hourlyStepsDateIsNewestDayWithRealStepsOnly() {
        WearableDaily real = day("2026-12-19", List.of(new WearableHour(8, 120, null, null, null),
                                                       new WearableHour(9, 300, null, null, null)));
        WearableDaily heartOnly = day("2026-12-20", List.of(new WearableHour(8, null, 70, 60, 90)));
        List<WearableHour> flat = new ArrayList<>();
        for (int h = 0; h < 14; h++) {
            flat.add(new WearableHour(h, 250, null, null, null));
        }
        WearableDaily spread = day("2026-12-21", flat);
        assertThat(WearableStatus.of(List.of(real, heartOnly, spread)).lastHourlyStepsDate())
                .isEqualTo(LocalDate.of(2026, 12, 19));
    }
}
