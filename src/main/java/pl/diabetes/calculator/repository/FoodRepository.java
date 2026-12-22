package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.Food;

import java.util.List;

@Repository
public interface FoodRepository extends JpaRepository<Food, String> {

    List<Food> findByUnit(String unit);

    /** Rows of [unit, number of foods]. */
    @Query("select f.unit, count(f) from Food f group by f.unit")
    List<Object[]> countByUnit();

    @Modifying
    @Query("update Food f set f.unit = :to where f.unit = :from")
    int renameUnit(String from, String to);
}
