package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.bolus.BolusOffer;
import pl.diabetes.calculator.bolus.BolusOfferService;

/** The bolus the watch offers after a food or a snack signal was added (docs §8.5). Read-only; the bolus itself is given in AAPS. */
@RestController
@RequestMapping("/bolus")
@RequiredArgsConstructor
public class BolusOfferController {

    private final BolusOfferService bolusOfferService;

    @GetMapping("/offer")
    public BolusOffer offer() {
        return bolusOfferService.now();
    }
}
