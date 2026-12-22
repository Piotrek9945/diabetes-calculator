package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.WearableHour;
import pl.diabetes.calculator.model.entity.WearableDaily;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityByHourTest {

    private static WearableDaily day(String date, Integer steps, WearableHour... hours) {
        WearableDaily w = new WearableDaily();
        w.setDate(LocalDate.parse(date));
        w.setSteps(steps);
        w.setHours(hours.length == 0 ? null : WearableHour.toJson(List.of(hours)));
        return w;
    }

    @Test
    @SuppressWarnings("unchecked")
    void averagesByHourAndWeekdayCountingMissingHoursAsZeroSteps() {
        // 2026-11-30 and 2026-12-07 are Mondays, 2026-12-04 is a Friday
        List<WearableDaily> days = List.of(
                day("2026-11-30", 3000, new WearableHour(7, 1000, 80, 60, 110), new WearableHour(17, 2000, 100, 70,
                                                                                                  140)),
                day("2026-12-04", 6000, new WearableHour(17, 6000, 120, 80, 160)),
                day("2026-12-07", 1000, new WearableHour(7, 1000, 90, 60, 120)),
                day("2026-12-05", 5000)); // no hourly data: left out

        Map<String, Object> p = (Map<String, Object>) ActivityByHour.profile(days, LocalDate.parse("2026-11-01"),
                                                                             LocalDate.parse("2026-12-08"));

        assertThat(p.get("dniZDanymiGodzinowymi")).isEqualTo(3);
        List<Map<String, Object>> hours = (List<Map<String, Object>>) p.get("godziny");
        assertThat(hours.get(7)).containsEntry("krokiSrednio", 667) // 2000 / 3 days
                                .containsEntry("tetnoSrednie", 85);
        assertThat(hours.get(3)).containsEntry("krokiSrednio", 0)
                                .containsEntry("tetnoSrednie", null);
        List<Map<String, Object>> weekdays = (List<Map<String, Object>>) p.get("dniTygodnia");
        assertThat(weekdays).extracting(r -> r.get("dzien"))
                            .containsExactly("poniedziałek", "piątek");
        assertThat(weekdays.get(0)).containsEntry("dni", 2)
                                   .containsEntry("krokiDziennie", 2000)
                                   .containsEntry("najaktywniejszeGodziny", List.of("07:00 (1000)", "17:00 (1000)"));
        Map<String, Map<String, Object>> parts = (Map<String, Map<String, Object>>) weekdays.get(1)
                                                                                         .get("poryDnia");
        assertThat(parts.get("popołudnie 12-18")).containsEntry("kroki", 6000)
                                                 .containsEntry("tetno", 120);
    }

    @Test
    void saysWhenThereIsNoHourlyData() {
        assertThat(ActivityByHour.profile(List.of(day("2026-12-05", 5000)), LocalDate.parse("2026-12-01"),
                                          LocalDate.parse("2026-12-08"))).asString()
                                                                         .startsWith("Brak danych godzinowych");
    }

    private static WearableHour[] flatDay(int stepsPerHour, int hrBase) {
        WearableHour[] hours = new WearableHour[24];
        for (int h = 0; h < 24; h++) {
            hours[h] = new WearableHour(h, stepsPerHour, hrBase + (h == 17 ? 30 : 0), hrBase - 5, hrBase + 40);
        }
        return hours;
    }

    @Test
    void detectsDailyTotalSpreadEvenly() {
        assertThat(ActivityByHour.flatSteps(day("2026-12-09", 5498, flatDay(229, 60)))).isTrue();
        assertThat(ActivityByHour.flatSteps(day("2026-12-09", 3000, new WearableHour(7, 1000, 80, 60, 110),
                                                new WearableHour(17, 2000, 100, 70, 140)))).isFalse();
        assertThat(ActivityByHour.flatSteps(day("2026-12-09", 3000))).isFalse();
        assertThat(ActivityByHour.flatSteps(null)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void flatDaysDoNotProduceHourlySteps() {
        List<WearableDaily> days = List.of(day("2026-12-08", 5193, flatDay(216, 60)),
                                           day("2026-12-09", 5498, flatDay(229, 60)));

        Map<String, Object> p = (Map<String, Object>) ActivityByHour.profile(days, LocalDate.parse("2026-12-01"),
                                                                             LocalDate.parse("2026-12-10"));

        assertThat(p).containsEntry("dniZDanymiGodzinowymi", 2)
                     .containsEntry("dniZRozklademKrokowWGodzinach", 0);
        List<Map<String, Object>> hours = (List<Map<String, Object>>) p.get("godziny");
        assertThat(hours.get(10)).containsEntry("krokiSrednio", null)
                                 .containsEntry("tetnoSrednie", 60);
        assertThat((List<String>) p.get("najwyzszeTetnoGodziny")).startsWith("17:00 (tętno 90)");
        Map<String, Object> table = (Map<String, Object>) p.get("dniGodzinowo");
        Map<String, Object> row = (Map<String, Object>) table.get("2026-12-09 środa");
        assertThat((String) row.get("tetno")).startsWith("60,60,60").contains(",90,");
        assertThat((String) row.get("kroki")).startsWith("brak rozkładu godzinowego");
        List<Map<String, Object>> weekdays = (List<Map<String, Object>>) p.get("dniTygodnia");
        assertThat(weekdays.get(0)).containsEntry("krokiDziennie", 5193) // daily totals still count
                                   .containsEntry("najaktywniejszeGodziny", List.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void realDaysStillCountWhenMixedWithFlatOnes() {
        List<WearableDaily> days = List.of(day("2026-12-08", 5193, flatDay(216, 60)),
                                           day("2026-12-09", 3000, new WearableHour(7, 1000, 80, 60, 110),
                                                               new WearableHour(17, 2000, 100, 70, 140)));

        Map<String, Object> p = (Map<String, Object>) ActivityByHour.profile(days, LocalDate.parse("2026-12-01"),
                                                                             LocalDate.parse("2026-12-10"));

        assertThat(p).containsEntry("dniZRozklademKrokowWGodzinach", 1);
        List<Map<String, Object>> hours = (List<Map<String, Object>>) p.get("godziny");
        assertThat(hours.get(17)).containsEntry("krokiSrednio", 2000);
        Map<String, Object> table = (Map<String, Object>) p.get("dniGodzinowo");
        assertThat((String) ((Map<String, Object>) table.get("2026-12-09 środa")).get("kroki")).startsWith("—,—")
                                                                                              .contains("1000");
    }

    @Test
    @SuppressWarnings("unchecked")
    void averagesActiveMinutesOnlyOverDaysThatHaveThem() {
        List<WearableDaily> days = List.of(
                day("2026-12-11", 3000, new WearableHour(7, 1000, 80, 60, 110, 20),
                    new WearableHour(17, 2000, 100, 70, 140, 40)),
                day("2026-12-12", 2000, new WearableHour(17, 2000, 100, 70, 140, 10)),
                day("2026-12-13", 1000, new WearableHour(17, 1000, 90, 70, 120))); // no active time: left out

        Map<String, Object> p = (Map<String, Object>) ActivityByHour.profile(days, LocalDate.parse("2026-12-01"),
                                                                             LocalDate.parse("2026-12-14"));

        List<Map<String, Object>> hours = (List<Map<String, Object>>) p.get("godziny");
        assertThat(hours.get(17)).containsEntry("aktywneMinutySrednio", 25);
        assertThat(hours.get(7)).containsEntry("aktywneMinutySrednio", 10);
        Map<String, Object> table = (Map<String, Object>) p.get("dniGodzinowo");
        assertThat((String) ((Map<String, Object>) table.get("2026-12-11 piątek")).get("aktywneMinuty"))
                .contains(",20,").endsWith("—,40,—,—,—,—,—,—");
        assertThat((Map<String, Object>) table.get("2026-12-13 niedziela")).doesNotContainKey("aktywneMinuty");
    }
}
