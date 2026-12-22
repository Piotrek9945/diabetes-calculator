package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.model.entity.DateTime;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.response.GramsResponse;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.LocalDateTime;
import java.util.List;


@Service
@RequiredArgsConstructor
public class MealHistoryService {

    static final int MAX_RECENT_FOOD_ITEMS = 100;

    private final MealHistoryRepository mealHistoryRepository;
    private final FoodCache foodCache;

    /**
     * Food items most recently added to a meal, newest first, without duplicates, with their current Nightscout data.
     * Items no longer in Nightscout are skipped, so the result may be shorter than {@code limit}.
     */
    public List<FoodItem> getRecentFoodItems(int limit) {
        if (limit < 1 || limit > MAX_RECENT_FOOD_ITEMS) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_RECENT_FOOD_ITEMS);
        }
        List<String> ids = mealHistoryRepository.findRecentFoodItemIds(PageRequest.of(0, limit));
        return foodCache.getFoodItemsByIds(ids);
    }

    public List<MealHistory> getByDate(DateTime date) {
        return mealHistoryRepository.findAllByDateBetween(LocalDateTime.of(date.getYear(),
                                                                           date.getMonth(),
                                                                           date.getDay(),
                                                                           0,
                                                                           0),
                                                          LocalDateTime.of(date.getYear(),
                                                                           date.getMonth(),
                                                                           date.getDay(),
                                                                           23,
                                                                           59));
    }

    public List<MealHistory> getByDateBetween(DateTime startDate, DateTime endDate) {
        return mealHistoryRepository.findAllByDateBetween(LocalDateTime.of(startDate.getYear(),
                                                                           startDate.getMonth(),
                                                                           startDate.getDay(),
                                                                           0,
                                                                           0),
                                                          LocalDateTime.of(endDate.getYear(),
                                                                           endDate.getMonth(),
                                                                           endDate.getDay(),
                                                                           0,
                                                                           0));
    }

    public GramsResponse getHistoricalFoodItemQueriedGrams(String foodItemId) {
        GramsResponse response = new GramsResponse();
        List<Double> counts = mealHistoryRepository.findAllByFoodItem__idOrderByDateDesc(foodItemId)
                                                   .stream()
                                                   .map(MealHistory::getCount)
                                                   .toList();
        response.setRecentGrams(counts);
        double sum = 0;
        for (Double count : counts) {
            sum += count;
        }
        response.setAverage(sum / counts.size());
        return response;
    }
}
