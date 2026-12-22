package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.FoodUnit;

@Repository
public interface FoodUnitRepository extends JpaRepository<FoodUnit, String> {
}
