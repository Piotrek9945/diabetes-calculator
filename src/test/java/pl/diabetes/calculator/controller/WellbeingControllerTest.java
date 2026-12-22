package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.model.entity.WellbeingCheckin;
import pl.diabetes.calculator.repository.WellbeingCheckinRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WellbeingControllerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final LocalDate WEEK = LocalDate.of(2026, 11, 30);

    private final WellbeingCheckinRepository repository = mock(WellbeingCheckinRepository.class);
    private final WellbeingController controller = new WellbeingController(repository, () -> TODAY);

    WellbeingControllerTest() {
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(repository.findByWeekStart(any())).thenReturn(Optional.empty());
    }

    private static WellbeingController.CheckinRequest valid() {
        return new WellbeingController.CheckinRequest(List.of(3, 4, 2, 5, 1), 5, 6, 7, 4, List.of("HYPO"),
                                                      List.of("SICK"), List.of(LocalDate.of(2026, 12, 2)),
                                                      " zmęczony ");
    }

    @Test
    void putCreatesCheckin() {
        var response = controller.put(WEEK, valid());

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(200);
        var body = (WellbeingController.CheckinResponse) response.getBody();
        assertThat(body.who5Score()).isEqualTo(60);
        assertThat(body.weekStart()).isEqualTo("2026-11-30");
        assertThat(body.weekEnd()).isEqualTo("2026-12-06");
        assertThat(body.note()).isEqualTo("zmęczony");
        assertThat(body.worseDays()).containsExactly("2026-12-02");
        verify(repository, times(1)).save(any());
    }

    @Test
    void putTwiceUpdatesSameWeek() {
        WellbeingCheckin existing = new WellbeingCheckin();
        UUID id = UUID.randomUUID();
        Instant created = Instant.parse("2026-12-01T10:00:00Z");
        existing.setId(id);
        existing.setWeekStart(WEEK);
        existing.setCreatedAt(created);
        when(repository.findByWeekStart(WEEK)).thenReturn(Optional.of(existing));

        controller.put(WEEK, valid());

        ArgumentCaptor<WellbeingCheckin> saved = ArgumentCaptor.forClass(WellbeingCheckin.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue()
                        .getId()).isEqualTo(id);
        assertThat(saved.getValue()
                        .getCreatedAt()).isEqualTo(created);
        assertThat(saved.getValue()
                        .getUpdatedAt()).isNotNull();
        assertThat(saved.getValue()
                        .getStress()).isEqualTo(5);
    }

    @Test
    void rejectsBadInput() {
        var ok = valid();
        assertThat(WellbeingController.validate(WEEK, ok, TODAY)).isNull();
        assertThat(WellbeingController.validate(WEEK.plusDays(1), ok, TODAY)).isNotNull();
        assertThat(WellbeingController.validate(LocalDate.of(2026, 12, 14), ok, TODAY)).isNotNull();
        assertThat(WellbeingController.validate(LocalDate.of(2026, 9, 7), ok, TODAY)).isNotNull();
        assertThat(WellbeingController.validate(WEEK, with(ok, List.of(3, 4, 2, 5), 5, 6, null, null, null, null),
                                                TODAY)).isNotNull();
        assertThat(WellbeingController.validate(WEEK, with(ok, List.of(3, 4, 2, 5, 6), 5, 6, null, null, null,
                                                           null), TODAY)).isNotNull();
        assertThat(WellbeingController.validate(WEEK, new WellbeingController.CheckinRequest(
                ok.who5(), null, 6, 7, 4, null, null, null, null), TODAY)).isNotNull();
        assertThat(WellbeingController.validate(WEEK, with(ok, null, 5, 11, null, null, null, null), TODAY))
                .isNotNull();
        assertThat(WellbeingController.validate(WEEK, with(ok, null, 5, 6, List.of("FOO"), null, null, null),
                                                TODAY)).isNotNull();
        assertThat(WellbeingController.validate(WEEK, with(ok, null, 5, 6, null, List.of("BAR"), null, null),
                                                TODAY)).isNotNull();
        assertThat(WellbeingController.validate(WEEK, with(ok, null, 5, 6, null, null,
                                                           List.of(LocalDate.of(2026, 12, 7)), null), TODAY))
                .isNotNull();
        assertThat(WellbeingController.validate(WEEK, with(ok, null, 5, 6, null, null, null, "x".repeat(501)),
                                                TODAY)).isNotNull();
    }

    @Test
    void invalidPutIsBadRequest() {
        var response = controller.put(WEEK.plusDays(1), valid());

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(400);
    }

    @Test
    void listsNewestFirst() {
        when(repository.findAllByWeekStartBetweenOrderByWeekStartDesc(any(), any())).thenReturn(List.of());

        controller.list(12);

        verify(repository).findAllByWeekStartBetweenOrderByWeekStartDesc(LocalDate.of(2026, 9, 14),
                                                                         LocalDate.of(2026, 12, 7));
    }

    @Test
    void getUnknownWeekIs404() {
        assertThat(controller.get(WEEK)
                             .getStatusCode()
                             .value()).isEqualTo(404);
    }

    /** {@code ok} with some fields replaced (null = keep). */
    private static WellbeingController.CheckinRequest with(WellbeingController.CheckinRequest ok, List<Integer> who5,
                                                           Integer stress, Integer energy, List<String> sources,
                                                           List<String> tags, List<LocalDate> worse, String note) {
        return new WellbeingController.CheckinRequest(who5 == null ? ok.who5() : who5,
                                                      stress == null ? ok.stress() : stress,
                                                      energy == null ? ok.energy() : energy, ok.sleepQuality(),
                                                      ok.diabetesBurden(), sources == null ? ok.distressSources()
                                                              : sources, tags == null ? ok.tags() : tags,
                                                      worse == null ? ok.worseDays() : worse,
                                                      note == null ? ok.note() : note);
    }
}
