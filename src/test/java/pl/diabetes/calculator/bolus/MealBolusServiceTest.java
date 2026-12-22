package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.entity.MealBolus;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.repository.MealBolusRepository;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The dose of a submission is the balance now, logged; the reminder's dose now is not logged. */
class MealBolusServiceTest {

    private final BolusContextService contextService = mock(BolusContextService.class);
    private final MealBolusRepository repository = mock(MealBolusRepository.class);
    private final MealBolusService service = new MealBolusService(contextService, repository,
                                                                  new MealBolusProperties(), new ReportProperties());

    MealBolusServiceTest() {
        // IC 10, ISF 50, BG at target 100, flat; 50 g in the balance, 1 U bolus IOB
        when(contextService.load(any(), anyList())).thenReturn(
                new BolusContext(Instant.now(), 100, 0.0, 0.0, 0.0, 50.0, 100.0, 10.0, 100, List.of())
                        .withBalance(new InsulinBalance(5.0, 50, 1.0, null), 0.0));
    }

    private static SingleFoodQueryResult food(int carbs) {
        FoodItem item = new FoodItem();
        item.set_id("f" + carbs);
        item.setName("f" + carbs);
        item.setPortion(1);
        item.setUnit("szt");
        item.setCarbs((double) carbs);
        item.setEnergy(50);
        return new SingleFoodQueryResult(new FoodQueryResult(CountModifier.NORMAL, 1.0, item, false));
    }

    @Test
    void aSubmissionGetsTheBalanceAndIsLogged() {
        BolusProposal b = service.proposeAndLog(List.of(food(30)));

        assertThat(b.proposedDose()).isEqualTo(3.5); // 5 × 0.9 − 1
        assertThat(b.requestCarbs()).isEqualTo(30.0);
        verify(repository).save(any(MealBolus.class));
    }

    @Test
    void aSubmissionWithoutCarbsGetsNoDose() {
        assertThat(service.proposeAndLog(List.of(food(0)))).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    void theDoseNowIsNotLogged() {
        assertThat(service.propose().proposedDose()).isEqualTo(3.5);
        verify(repository, never()).save(any());
    }
}
