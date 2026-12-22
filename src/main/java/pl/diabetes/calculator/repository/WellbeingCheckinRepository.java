package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.WellbeingCheckin;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WellbeingCheckinRepository extends JpaRepository<WellbeingCheckin, UUID> {

    Optional<WellbeingCheckin> findByWeekStart(LocalDate weekStart);

    List<WellbeingCheckin> findAllByWeekStartBetweenOrderByWeekStartDesc(LocalDate from, LocalDate to);
}
