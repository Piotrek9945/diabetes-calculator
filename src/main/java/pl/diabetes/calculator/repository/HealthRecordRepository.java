package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.HealthRecord;

import java.util.List;
import java.util.UUID;

@Repository
public interface HealthRecordRepository extends JpaRepository<HealthRecord, UUID> {

    List<HealthRecord> findAllByOrderByDateAsc();

    List<HealthRecord> findAllByOrderByDateDesc();
}
