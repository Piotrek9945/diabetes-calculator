package pl.diabetes.calculator.bolus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.report.ReportProperties;

import java.time.Instant;

/**
 * Read-only check of the live meal bolus context against a real Nightscout:
 * NS_LIVE_URL=https://ns.example/ ./gradlew test --tests '*LiveBolusContextTest' -i
 */
@EnabledIfEnvironmentVariable(named = "NS_LIVE_URL", matches = ".+")
class LiveBolusContextTest {

    @Test
    void printsContextAndProposalFor50g() {
        MealBolusProperties properties = new MealBolusProperties();
        BolusContext c = new BolusContextService(NightscoutReadClient.forBaseUrl(System.getenv("NS_LIVE_URL")),
                                                 properties, new StepsService(new pl.diabetes.calculator.client.HomeAssistantReadClient(
                System.getenv().getOrDefault("HA_URL", ""), System.getenv().getOrDefault("HA_TOKEN", "")), properties),
                                                 new ReportProperties(), new pl.diabetes.calculator.config.MealBolusReminderProperties()).load(Instant.now());
        System.out.println("LIVE " + c);
        BolusProposal now = BolusCalculator.propose(c, properties, "obiad", 0);
        System.out.println("LIVE " + (now == null ? "no proposal" : BolusCalculator.line(now)));
    }
}
