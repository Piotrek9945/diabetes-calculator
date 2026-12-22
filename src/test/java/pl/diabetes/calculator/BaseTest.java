package pl.diabetes.calculator;

import pl.diabetes.calculator.injection.BlockedIndexRepository;
import pl.diabetes.calculator.injection.InjectionRepository;
import pl.diabetes.calculator.foodlookup.AiFoodLookupService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import pl.diabetes.calculator.cache.MockedFoodCacheConfig;
import pl.diabetes.calculator.cache.MockedNightscoutWriteClientConfig;
import pl.diabetes.calculator.cache.MockedProfileCacheConfig;
import pl.diabetes.calculator.repository.DoctorQuestionRepository;
import pl.diabetes.calculator.repository.EquipmentRepository;
import pl.diabetes.calculator.repository.MealHistoryRepository;
import pl.diabetes.calculator.repository.AutomationRepository;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.repository.ProfileNoteRepository;
import pl.diabetes.calculator.repository.SupplementDecisionRepository;
import pl.diabetes.calculator.repository.SupplementRepository;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.UnexpectedQueryRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.repository.WellbeingCheckinRepository;

@SpringBootTest
@Import({MockedFoodCacheConfig.class, pl.diabetes.calculator.cache.MockedFoodUnitCacheConfig.class, MockedNightscoutWriteClientConfig.class, MockedProfileCacheConfig.class})
public abstract class BaseTest {
    @MockBean
    public OpenEntityManagerInViewInterceptor openEntityManagerInViewInterceptor;

    @MockBean
    public EntityManagerFactory entityManagerFactory;

    @MockBean
    public HikariDataSource hikariDataSource;

    // my repos

    @MockBean
    public EquipmentRepository equipmentRepository;

    @MockBean
    public MealHistoryRepository mealHistoryRepository;

    @MockBean
    public pl.diabetes.calculator.repository.FoodRepository foodRepository;

    @MockBean
    public pl.diabetes.calculator.repository.FoodUnitRepository foodUnitRepository;

    @MockBean
    public ProfileNoteRepository profileNoteRepository;
    
    @MockBean
    public UnexpectedQueryRepository unexpectedQueryRepository;

    @MockBean
    public HealthRecordRepository healthRecordRepository;

    @MockBean
    public WeeklyReportRepository weeklyReportRepository;

    @MockBean
    public WearableDailyRepository wearableDailyRepository;

    @MockBean
    public MonthlyHealthReportRepository monthlyHealthReportRepository;

    @MockBean
    public AutomationRepository automationRepository;

    @MockBean
    public SupplementRepository supplementRepository;

    @MockBean
    public SupplementDecisionRepository supplementDecisionRepository;

    @MockBean
    public WellbeingCheckinRepository wellbeingCheckinRepository;

    @MockBean
    public InjectionRepository injectionRepository;

    @MockBean
    public BlockedIndexRepository blockedIndexRepository;

    @MockBean
    public pl.diabetes.calculator.repository.MealBolusRepository mealBolusRepository;

    @MockBean
    public pl.diabetes.calculator.repository.MealFollowUpCheckRepository mealFollowUpCheckRepository;

    /**
     * The dose of a submission is stubbed as the plain {@code carbs / ICR} of the request (no CGM, no IOB, fraction 1):
     * the replies are compared whole and the calculation itself has its own tests (BolusCalculatorTest,
     * MealServiceTest). Compare without the calculation line ({@link #withoutCalculation}).
     */
    @MockBean
    public pl.diabetes.calculator.bolus.MealBolusService mealBolusService;

    @org.junit.jupiter.api.BeforeEach
    void plainCarbDose() {
        org.mockito.Mockito.when(mealBolusService.proposeAndLog(org.mockito.ArgumentMatchers.any()))
                           .thenAnswer(i -> plainProposal(i.getArgument(0)));
    }

    private static pl.diabetes.calculator.bolus.BolusProposal plainProposal(
            java.util.List<pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult> foods) {
        double carbs = pl.diabetes.calculator.equivalent.calculator.model.CarbEquivalent.combine(foods)
                                                                                         .getGrams();
        double ic = pl.diabetes.calculator.cache.MockedProfileCacheConfig.INSULIN_CARB_RATIO;
        var context = new pl.diabetes.calculator.bolus.BolusContext(java.time.Instant.now(), null, null, 0.0, null,
                                                                     null, null, ic, 100, java.util.List.of("CGM"))
                .withBalance(new pl.diabetes.calculator.bolus.InsulinBalance(carbs / ic, carbs, 0, null), 0.0);
        var properties = new pl.diabetes.calculator.bolus.MealBolusProperties();
        properties.setFractionBreakfast(1);
        properties.setFractionLunch(1);
        properties.setFractionDinner(1);
        properties.setFractionLate(1);
        properties.setActivityEnabled(false);
        return pl.diabetes.calculator.bolus.BolusCalculator.propose(context, properties, "obiad", carbs);
    }

    /** The reply without its last line "🧪 Sposób obliczenia: …" and the empty line before it. */
    protected static String withoutCalculation(String reply) {
        return reply == null ? null : reply.replaceAll("(\\r?\\n)*🧪 Sposób obliczenia:[^\\r\\n]*$", "");
    }

    @MockBean
    public DoctorQuestionRepository doctorQuestionRepository;

    // never a paid AI call from a Spring test (the API keys may be in the environment)
    @MockBean
    public AiFoodLookupService aiFoodLookupService;


}
