package pl.diabetes.calculator.cache;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.time.*;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DuplicateMealGuardTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-30T12:00:00Z"));
    private final DuplicateMealGuard guard = new DuplicateMealGuard(clock);

    private static SingleFoodQueryResult food(String id, String name, double count, CountModifier modifier) {
        FoodItem item = new FoodItem();
        item.set_id(id);
        item.setName(name);
        item.setPortion(1);
        item.setUnit("sztuka");
        item.setCarbs(10.0);
        item.setEnergy(50);
        return new SingleFoodQueryResult(new FoodQueryResult(modifier, count, item, false));
    }

    private static SingleFoodQueryResult apple(double count) {
        return food("1", "jabłko", count, CountModifier.NORMAL);
    }

    private static SingleFoodQueryResult bread(double count) {
        return food("2", "chleb", count, CountModifier.NORMAL);
    }

    @Test
    void firstSubmissionIsAccepted() {
        assertThat(guard.tryRegister(List.of(apple(1)))).isTrue();
    }

    @Test
    void sameResultWithinOneMinuteIsRejected() {
        guard.tryRegister(List.of(apple(1)));
        clock.advance(Duration.ofSeconds(59));

        assertThat(guard.tryRegister(List.of(apple(1)))).isFalse();
    }

    @Test
    void sameResultAfterOneMinuteIsAccepted() {
        guard.tryRegister(List.of(apple(1)));
        clock.advance(Duration.ofMinutes(1));

        assertThat(guard.tryRegister(List.of(apple(1)))).isTrue();
    }

    @Test
    void rejectedDuplicateDoesNotExtendTheWindow() {
        guard.tryRegister(List.of(apple(1)));
        clock.advance(Duration.ofSeconds(40));
        assertThat(guard.tryRegister(List.of(apple(1)))).isFalse();
        clock.advance(Duration.ofSeconds(20));

        assertThat(guard.tryRegister(List.of(apple(1)))).isTrue();
    }

    @Test
    void differentCountIsAccepted() {
        guard.tryRegister(List.of(apple(1)));

        assertThat(guard.tryRegister(List.of(apple(2)))).isTrue();
    }

    @Test
    void differentModifierIsAccepted() {
        guard.tryRegister(List.of(apple(1)));

        assertThat(guard.tryRegister(List.of(food("1", "jabłko", 1, CountModifier.BIG)))).isTrue();
    }

    @Test
    void differentFoodIsAccepted() {
        guard.tryRegister(List.of(apple(1)));

        assertThat(guard.tryRegister(List.of(bread(1)))).isTrue();
    }

    @Test
    void onlyThePreviousSubmissionIsCompared() {
        guard.tryRegister(List.of(apple(1)));
        guard.tryRegister(List.of(bread(1)));

        assertThat(guard.tryRegister(List.of(apple(1)))).isTrue();
    }

    @Test
    void sameFoodsInDifferentOrderAreRejected() {
        guard.tryRegister(List.of(apple(1), bread(2)));

        assertThat(guard.tryRegister(List.of(bread(2), apple(1)))).isFalse();
    }

    @Test
    void subsetOfPreviousMultiFoodSubmissionIsAccepted() {
        guard.tryRegister(List.of(apple(1), bread(2)));

        assertThat(guard.tryRegister(List.of(apple(1)))).isTrue();
    }

    @Test
    void resetAllowsTheSameResultAgain() {
        guard.tryRegister(List.of(apple(1)));
        guard.reset();

        assertThat(guard.tryRegister(List.of(apple(1)))).isTrue();
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
