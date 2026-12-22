package pl.diabetes.calculator.foodlookup;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.cache.ProfileCache;
import pl.diabetes.calculator.exception.FoodQueryException;
import pl.diabetes.calculator.helpers.CountParser;
import pl.diabetes.calculator.helpers.Emoji;
import pl.diabetes.calculator.helpers.FoodSearchService;
import pl.diabetes.calculator.helpers.MessageResponseUtil;
import pl.diabetes.calculator.helpers.StuckNameAndUnitFixer;
import pl.diabetes.calculator.helpers.TextUtil;
import pl.diabetes.calculator.helpers.UnitParser;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQuery;
import pl.diabetes.calculator.model.FoodQueryBuilder;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.FoodQueryType;
import pl.diabetes.calculator.model.PreparedText;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.photo.AgreementFlag;
import pl.diabetes.calculator.model.entity.FoodUnit;
import pl.diabetes.calculator.service.FoodService;
import pl.diabetes.calculator.service.FoodUnitService;
import pl.diabetes.calculator.service.MealService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * "Dodaj posiłek" with a food that is not in the food DB: asks AI for its nutrition values and keeps the
 * proposal until the user answers "Tak" (save the food in the food DB and add it to the meal) or "Nie" (forget it).
 * One proposal at a time (single user); a new one replaces the old one, and it expires after {@link #TTL}.
 */
@Service
@Slf4j
public class FoodProposalService {

    /** The reply when nothing is found, in the food DB or by AI. */
    public static final String NOT_FOUND = Emoji.QUESTION_MARK.getUnicode() + " Nie znaleziono posiłku w bazie danych";

    static final Duration TTL = Duration.ofMinutes(10);
    static final String REJECTED = "Odrzucono posiłek";
    private static final String SEPARATOR = "-----";

    private final FoodQueryBuilder foodQueryBuilder;
    private final AiFoodLookupService aiFoodLookupService;
    private final FoodService foodService;
    private final MealService mealService;
    private final FoodUnitService foodUnitService;
    private final ProfileCache profileCache;
    private final Clock clock;
    private final AtomicReference<PendingFood> pending = new AtomicReference<>();

    @Autowired
    public FoodProposalService(FoodQueryBuilder foodQueryBuilder, AiFoodLookupService aiFoodLookupService,
                               FoodService foodService, MealService mealService, FoodUnitService foodUnitService,
                               ProfileCache profileCache) {
        this(foodQueryBuilder, aiFoodLookupService, foodService, mealService, foodUnitService,
             profileCache, Clock.systemUTC());
    }

    FoodProposalService(FoodQueryBuilder foodQueryBuilder, AiFoodLookupService aiFoodLookupService,
                        FoodService foodService, MealService mealService, FoodUnitService foodUnitService,
                        ProfileCache profileCache, Clock clock) {
        this.foodQueryBuilder = foodQueryBuilder;
        this.aiFoodLookupService = aiFoodLookupService;
        this.foodService = foodService;
        this.mealService = mealService;
        this.foodUnitService = foodUnitService;
        this.profileCache = profileCache;
        this.clock = clock;
    }

    /**
     * @param query one food (no " i "), already normalized like for {@code POST /food/query}
     * @return the proposal to show; the "not found" reply with the reason when the AI models gave no answer at all;
     * empty when the query has no food name or AI does not know the food
     */
    public Optional<String> propose(String query) {
        FoodQuery foodQuery;
        try {
            foodQuery = foodQueryBuilder.build(query);
        } catch (FoodQueryException e) {
            return Optional.empty();
        }
        String queryName = foodQuery.getName();
        boolean withCount = foodQuery.getType() == FoodQueryType.WITH_COUNT;
        // the unit the user said is kept; otherwise the models choose one of the food DB or propose a new one
        String givenUnit = withCount && foodQuery.getUnitWord() != null ? foodQuery.getUnit() : null;
        CountModifier modifier = withCount ? foodQuery.getCountModifier()
                : parseModifier(StuckNameAndUnitFixer.applyIfNeeded(new PreparedText(query)));
        if (modifier == null) {
            modifier = CountModifier.NORMAL;
        }
        List<String> units = UnitParser.getUnits()
                                       .stream()
                                       .map(FoodUnit::getName)
                                       .toList();
        FoodLookupRequest request = new FoodLookupRequest(query, queryName, givenUnit, withCount, units);

        Optional<FoodLookupAnswer> answer = aiFoodLookupService.lookup(request);
        if (answer.isEmpty()) {
            return Optional.empty();
        }
        if (!answer.get().known()) {
            return Optional.of(NOT_FOUND + MessageResponseUtil.ENTER + "Powód: " + answer.get().reason());
        }
        String unit = answer.get()
                            .unit() != null ? answer.get()
                                                    .unit() : givenUnit != null ? givenUnit : "sztuka";
        int portion = FoodLookupRequest.portion(unit);
        double count = withCount ? foodQuery.getCount() : portion;
        FoodItem item = toFoodItem(answer.get(), unit, portion);
        PendingFood proposal = new PendingFood(item, queryName, count, modifier, clock.instant(), answer.get());
        pending.set(proposal);
        log.info("Pending AI food ({}): {}, {} x {}", answer.get().modelLabel(), item, count, modifier);
        return Optional.of(proposalMessage(proposal));
    }

    /**
     * "Tak": saves the pending food in the food DB and adds it to the meal.
     *
     * @return the usual meal summary, or "" when nothing is pending
     */
    public String confirm() {
        PendingFood proposal = takePending();
        if (proposal == null) {
            return "";
        }
        FoodItem item = proposal.item();
        String identifier;
        try {
            addNewUnit(proposal.answer());
            identifier = foodService.add(dbNames(item, proposal.queryName()), item.getUnit(), item.getPortion(),
                                         item.getCarbs(), item.getEnergy())
                                    .get_id();
        } catch (RuntimeException e) {
            log.error("Could not save AI food '{}' in the food DB", item.getName(), e);
            // keep it, so "Tak" can be repeated
            pending.compareAndSet(null, proposal);
            String reason = e instanceof IllegalArgumentException ? e.getMessage()
                    : "Nie udało się dodać posiłku do bazy";
            return Emoji.ERROR.getUnicode() + " " + reason;
        }
        item.set_id(identifier);
        return mealService.submitMeals(List.of(proposal.result()));
    }

    /** A new unit the models proposed is added to the food DB first (unless it was added meanwhile). */
    private void addNewUnit(FoodLookupAnswer answer) {
        if (!answer.newUnit() || answer.unit() == null || foodUnitService.exists(answer.unit())) {
            return;
        }
        foodUnitService.add(answer.unit(), answer.unitPlural(), answer.unitForms());
        log.info("New unit '{}' of an AI food added", answer.unit());
    }

    /**
     * "Nie": forgets the pending food.
     *
     * @return "Odrzucono posiłek", or "" when nothing is pending (Home Assistant says nothing)
     */
    public String reject() {
        PendingFood proposal = pending.getAndSet(null);
        if (proposal == null) {
            return "";
        }
        log.info("Pending AI food '{}' rejected", proposal.item().getName());
        return REJECTED;
    }

    private PendingFood takePending() {
        PendingFood proposal = pending.getAndSet(null);
        if (proposal == null) {
            return null;
        }
        if (proposal.createdAt().plus(TTL).isBefore(clock.instant())) {
            log.info("Pending AI food '{}' expired", proposal.item().getName());
            return null;
        }
        return proposal;
    }

    private String proposalMessage(PendingFood proposal) {
        SingleFoodQueryResult result = proposal.result();
        List<String> response = new ArrayList<>();
        response.add(Emoji.QUESTION_MARK.getUnicode() + flagIcon(proposal.answer()) + " Nowy posiłek:");
        FoodLookupAnswer answer = proposal.answer();
        SingleFoodQueryResult.addFoodItemRow(response, result.getCount(), result.getCountModifier(), result.getItem(),
                                             answer.newUnit() ? answer.unitPlural() : null);
        SingleFoodQueryResult.addInsulinCarbProteinFat(response, profileCache, result.getCarbEquivalent(),
                                                       result.getProteinFatEquivalent());
        addPer100g(response, proposal.answer());
        if (proposal.answer().reason() != null) {
            response.add("Powód: " + proposal.answer().reason());
        }
        if (proposal.answer().newUnit()) {
            response.add("Nowa jednostka: " + proposal.answer().unit() + " (" + proposal.answer().unitPlural() + ")");
        }
        response.add("Czy dodać do bazy?");
        return String.join(MessageResponseUtil.ENTER, response);
    }

    /** The yellow or red flag right after the question mark; nothing when the models are sure of the values. */
    private static String flagIcon(FoodLookupAnswer answer) {
        return answer.flag() == AgreementFlag.GREEN ? "" : answer.flag().icon();
    }

    /** Nutrition per 100 g between "-----" lines, so foods counted in units can be compared with labels. */
    private static void addPer100g(List<String> response, FoodLookupAnswer answer) {
        response.add(SEPARATOR);
        response.add("Wartości odżywcze w 100 g:");
        response.add("Węglowodany: " + Math.round(answer.per100g(answer.carbs())) + " g");
        response.add("Białko: " + Math.round(answer.per100g(answer.protein())) + " g");
        response.add("Tłuszcz: " + Math.round(answer.per100g(answer.fat())) + " g");
        response.add("Energia: " + Math.round(answer.per100g(answer.energy())) + " kcal");
        response.add(SEPARATOR);
    }

    private static FoodItem toFoodItem(FoodLookupAnswer answer, String unit, int portion) {
        FoodItem item = new FoodItem();
        item.setType("food");
        item.setCategory("");
        item.setSubcategory("");
        item.setName(answer.name());
        item.setUnit(unit);
        item.setPortion(portion);
        item.setCarbs(Math.round(answer.carbs() * 10) / 10.0);
        // the food DB keeps only carbs and kcal (fat and protein 0); WBT comes from the energy, so it must be set
        item.setProtein(0);
        item.setFat(0);
        long energy = Math.round(answer.energy());
        item.setEnergy((int) (energy > 0 ? energy : Math.round((4 * answer.carbs() + 4 * answer.protein()
                                                                + 9 * answer.fat()))));
        item.setGi(2);
        return item;
    }

    /**
     * The AI name, plus the name from the query as a second name when the food search would not find the AI name by
     * the query name, so the same "Dodaj posiłek" finds this food next time.
     */
    static List<String> dbNames(FoodItem item, String queryName) {
        boolean found = queryName != null && FoodSearchService.matches(item.nameList(), queryName);
        String queryAlias = queryName == null ? "" : queryName.trim();
        if (found || queryAlias.isEmpty() || queryAlias.equalsIgnoreCase(item.getName()
                                                                              .trim())) {
            return List.of(item.getName()
                               .trim());
        }
        return List.of(item.getName()
                           .trim(), queryAlias);
    }

    private static CountModifier parseModifier(PreparedText query) {
        for (int i = 0; i < 4; i++) {
            String word = TextUtil.getWord(query, i);
            if (word != null && CountParser.isMultiplier(word)) {
                return CountParser.parseMultiplier(word)
                                  .orElse(CountModifier.NORMAL);
            }
        }
        return CountModifier.NORMAL;
    }

    record PendingFood(FoodItem item, String queryName, double count, CountModifier modifier, Instant createdAt,
                       FoodLookupAnswer answer) {

        SingleFoodQueryResult result() {
            return new SingleFoodQueryResult(new FoodQueryResult(modifier, count, item, false));
        }
    }
}
