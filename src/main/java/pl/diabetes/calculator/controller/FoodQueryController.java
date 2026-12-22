package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.exception.FoodQueryException;
import pl.diabetes.calculator.foodlookup.FoodProposalService;
import pl.diabetes.calculator.helpers.Emoji;
import pl.diabetes.calculator.model.FoodQueryExecutor;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.request.FoodRequest;
import pl.diabetes.calculator.model.request.QueryRequest;
import pl.diabetes.calculator.model.response.FoodResponse;
import pl.diabetes.calculator.model.response.GramsResponse;
import pl.diabetes.calculator.service.FoodService;
import pl.diabetes.calculator.service.MealHistoryService;
import pl.diabetes.calculator.service.MealService;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("food")
@RequiredArgsConstructor
@Slf4j
public class FoodQueryController {

    private final FoodQueryExecutor foodQueryExecutor;
    private final FoodCache foodCache;
    private final MealService mealService;
    private final MealHistoryService mealHistoryService;
    private final FoodProposalService foodProposalService;
    private final FoodService foodService;

    private static void prepareQuery(QueryRequest queryRequest) {
        String query = queryRequest.getQuery();
        if (query.contains(",")) {
            log.info("Removing commas from query: '{}'", query);
            queryRequest.setQuery(query.replaceAll(",", ""));
        }
        if (query.endsWith(".")) {
            log.info("Removing trailing dot from query: '{}'", query);
            queryRequest.setQuery(query.substring(0, query.length() - 1));
        }
    }

    @PostMapping("/query")
    public ResponseEntity<String> queryFoodAndAddToMeal(@RequestBody QueryRequest queryRequest) {
        log.info("Incoming query: '{}'", queryRequest);
        prepareQuery(queryRequest);
        List<FoodQueryResult> queryResults;
        try {
            queryResults = foodQueryExecutor.executeQuery(queryRequest.getQuery());
        } catch (FoodQueryException e) {
            log.error(e.getMessage());
            return ResponseEntity.ok(e.getMessage());
        }
        return ResponseEntity.ok(queryFoodsAndAddToMeal(queryRequest.getQuery(), queryResults));
    }

    /** "Tak" in Home Assistant: saves the pending AI food in the food DB and adds it to the meal; "" if none pending. */
    @PostMapping(value = "/pending/confirm", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> confirmPendingFood() {
        return ResponseEntity.ok(foodProposalService.confirm());
    }

    /** "Nie" in Home Assistant: forgets the pending AI food; "" when nothing is pending. */
    @DeleteMapping(value = "/pending", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> rejectPendingFood() {
        return ResponseEntity.ok(foodProposalService.reject());
    }

    @GetMapping
    public ResponseEntity<List<FoodResponse>> getFoodList() {
        return ResponseEntity.ok(FoodResponse.of(foodCache.getFoodItems()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<FoodResponse> getFood(@PathVariable String id) {
        return ResponseEntity.of(foodService.get(id)
                                            .map(FoodResponse::of));
    }

    /** {@code {"count": N}}: meals in the history with this food, renamed when its main name changes. */
    @GetMapping("/{id}/meals/count")
    public ResponseEntity<java.util.Map<String, Long>> getFoodMealCount(@PathVariable String id) {
        return ResponseEntity.ok(java.util.Map.of("count", foodService.mealCount(id)));
    }

    /** Adds a food to the food DB; 400 with the Polish reason when a value is missing or wrong. */
    @PostMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> addFood(@RequestBody FoodRequest request) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                                 .body(FoodResponse.of(foodService.add(request.names(), request.unit(),
                                                                       request.portion(), request.carbs(),
                                                                       request.energy())));
        } catch (IllegalArgumentException e) {
            return badRequest(e);
        }
    }

    /** Changes a food; 404 when there is none with this id, 400 when a value is missing or wrong. */
    @PutMapping(value = "/{id}", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> updateFood(@PathVariable String id, @RequestBody FoodRequest request) {
        try {
            return ResponseEntity.of(foodService.update(id, request.names(), request.unit(), request.portion(),
                                                        request.carbs(), request.energy())
                                                .map(FoodResponse::of));
        } catch (IllegalArgumentException e) {
            return badRequest(e);
        }
    }

    /** Removes a food for good, by the {@code _id} served in {@code GET /food}; 404 when there is none. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteFood(@PathVariable String id) {
        return foodService.delete(id) ? ResponseEntity.noContent()
                                                      .build() : ResponseEntity.notFound()
                                                                               .build();
    }

    @GetMapping("/grams/{foodItemId}")
    public ResponseEntity<GramsResponse> getHistoricalFoodItemQueriedGrams(@PathVariable String foodItemId) {
        return ResponseEntity.ok(mealHistoryService.getHistoricalFoodItemQueriedGrams(foodItemId));
    }

    @GetMapping("/recent")
    public ResponseEntity<List<FoodResponse>> getRecentFoodItems(@RequestParam(defaultValue = "30") int limit) {
        try {
            return ResponseEntity.ok(FoodResponse.of(mealHistoryService.getRecentFoodItems(limit)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                                 .build();
        }
    }

    private static ResponseEntity<String> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest()
                             .contentType(org.springframework.http.MediaType.parseMediaType("text/plain;charset=UTF-8"))
                             .body(e.getMessage());
    }

    private String queryFoodsAndAddToMeal(String query, List<FoodQueryResult> queryResults) {
        switch (queryResults.get(0)
                            .getType()) {
            case NOTHING -> {
                if (queryResults.size() == 1 && !query.contains(" i ")) {
                    Optional<String> proposal = foodProposalService.propose(query);
                    if (proposal.isPresent()) {
                        return proposal.get();
                    }
                }
                return FoodProposalService.NOT_FOUND;
            }

            case SINGLE -> {
                SingleFoodQueryResult result = new SingleFoodQueryResult(queryResults.get(0));
                return mealService.submitMeals(List.of(result));
            }

            case MULTIPLE -> {
                return mealService.submitMeals(queryResults.stream()
                                                           .map(SingleFoodQueryResult::new)
                                                           .toList());
            }

            default -> throw new RuntimeException("Unexpected query result type");
        }
    }
}