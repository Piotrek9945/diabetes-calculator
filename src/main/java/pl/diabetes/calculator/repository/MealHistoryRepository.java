package pl.diabetes.calculator.repository;


import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.MealHistory;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface MealHistoryRepository extends JpaRepository<MealHistory, UUID> {

    List<MealHistory> findAllByDateBetween(LocalDateTime startLocalDateTime, LocalDateTime endLocalDateTime);

    List<MealHistory> findAllByFoodItem__idOrderByDateDesc(String id);

    /** Number of meals in the history with this food. */
    long countByFoodItem__id(String id);

    /**
     * Gives every meal of this food the food's (new) main name, so the reports, which group by name, keep counting it
     * as one food (AD-22). Run in the transaction that changes the food.
     *
     * @return the number of changed rows
     */
    @Modifying
    @Query("""
            update MealHistory m set m.foodItem.name = :name
            where m.foodItem._id = :id and (m.foodItem.name is null or m.foodItem.name <> :name)
            """)
    int renameFood(@Param("id") String id, @Param("name") String name);

    List<MealHistory> findAllByDateAfterOrderByDateDesc(LocalDateTime from);

    /** The rows of one meal whose WBT was sent (they share its start time). */
    List<MealHistory> findAllByExtendedCarbsAt(Instant extendedCarbsAt);

    /**
     * Distinct food item ids, ordered by the time each one was last added to a meal (newest first).
     */
    @Query("""
            select m.foodItem._id from MealHistory m
            where m.foodItem._id is not null
            group by m.foodItem._id
            order by max(m.date) desc
            """)
    List<String> findRecentFoodItemIds(Pageable pageable);

    /** Rows of [food id, number of meals with it]: how often each food was eaten, for ties in the food search. */
    @Query("""
            select m.foodItem._id, count(m) from MealHistory m
            where m.foodItem._id is not null
            group by m.foodItem._id
            """)
    List<Object[]> countMealsByFood();
}
