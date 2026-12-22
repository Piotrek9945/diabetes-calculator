package pl.diabetes.calculator.bolus;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.config.SnackSignalProperties;
import pl.diabetes.calculator.service.SnackSignalService;

/** The bolus the watch offers, see {@link BolusOffer}. */
@Service
@RequiredArgsConstructor
public class BolusOfferService {

    private final MealBolusService mealBolusService;
    private final SnackSignalService snackSignalService;
    private final MealBolusProperties bolusProperties;
    private final SnackSignalProperties snackProperties;

    /** Read-only: the foods are in Nightscout already, so the balance has them. */
    public BolusOffer now() {
        return BolusOffer.of(mealBolusService.propose(), bolusProperties, snackProperties,
                            snackSignalService.recentSignalGrams());
    }
}
