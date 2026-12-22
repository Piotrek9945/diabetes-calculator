package pl.diabetes.calculator.model;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.exception.FoodQueryException;
import pl.diabetes.calculator.helpers.FoodSearchService;
import pl.diabetes.calculator.model.entity.UnexpectedQuery;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.UnexpectedQueryRepository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Runs a query: every food of it ("... i ...") is parsed and the closest food of the food DB is taken (docs §8.4).
 * A food not found is saved as an {@link UnexpectedQuery}.
 */
@Component
@RequiredArgsConstructor
public class FoodQueryExecutor {

    private final FoodSearchService foodSearchService;
    private final FoodQueryBuilder foodQueryBuilder;
    private final UnexpectedQueryRepository unexpectedQueryRepository;

    public List<FoodQueryResult> executeQuery(String query) throws FoodQueryException {
        List<String> subqueries = Arrays.stream(query.split(" i "))
                                        .toList();
        List<FoodQueryResult> list = new ArrayList<>();
        for (String subquery : subqueries) {
            boolean isMultiple = subqueries.size() > 1;
            FoodQueryResult result = executeSubQuery(subquery, isMultiple);
            if (result.getItems()
                      .size() != 1) {
                unexpectedQueryRepository.save(new UnexpectedQuery(query));
            }
            list.add(result);
        }
        long multipleResultCount = list.stream()
                                       .filter(result -> FoodQueryResultType.MULTIPLE.equals(result.getType()))
                                       .count();
        if (multipleResultCount == list.size()) {
            return list;
        }
        return list.stream()
                   .filter(result -> !FoodQueryResultType.MULTIPLE.equals(result.getType()))
                   .toList();
    }

    private FoodQueryResult executeSubQuery(String query, boolean isMultiple) throws FoodQueryException {
        FoodQuery foodQuery = foodQueryBuilder.build(query);
        if (foodQuery.getType() == FoodQueryType.WITH_COUNT) {
            Optional<FoodItem> found = foodSearchService.best(foodQuery.getName(), foodQuery.getUnit());
            if (found.isEmpty() && foodQuery.getUnitWord() == null) {
                // a count without a unit: pieces first, else another unit that is not grams
                found = foodSearchService.bestCounted(foodQuery.getName());
            }
            if (found.isEmpty() && foodQuery.getUnitWord() != null) {
                // the unit word may be part of the name: "5 paluszków rybnych" of a food counted in pieces
                found = foodSearchService.best(foodQuery.getUnitWord() + " " + foodQuery.getName(), "sztuka");
            }
            return found.map(item -> new FoodQueryResult(foodQuery.getCountModifier(), foodQuery.getCount(), item,
                                                         isMultiple))
                        .orElseGet(FoodQueryResult::new);
        }
        // no count and no unit: one of the closest food (one portion, 100 g, for a food in grams)
        return foodSearchService.best(foodQuery.getName())
                                .map(item -> new FoodQueryResult(foodQuery.getCountModifier(),
                                                                 "g".equals(item.getUnit()) && item.getPortion() != null
                                                                         ? item.getPortion()
                                                                               .doubleValue() : 1.0,
                                                                 item, isMultiple))
                                .orElseGet(FoodQueryResult::new);
    }
}
