package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.MealBolus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface MealBolusRepository extends JpaRepository<MealBolus, UUID> {

    List<MealBolus> findAllByCreatedAtBetweenOrderByCreatedAtAsc(Instant from, Instant to);
}
