package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.WearableDaily;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface WearableDailyRepository extends JpaRepository<WearableDaily, LocalDate> {

    List<WearableDaily> findAllByDateBetweenOrderByDateAsc(LocalDate from, LocalDate to);
}
