package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.SupplementDecision;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SupplementDecisionRepository extends JpaRepository<SupplementDecision, UUID> {

    List<SupplementDecision> findAllByOrderByDateDesc();

    List<SupplementDecision> findAllByReportId(UUID reportId);

    Optional<SupplementDecision> findFirstByReportIdAndRecommendationNameIgnoreCase(UUID reportId, String name);
}
