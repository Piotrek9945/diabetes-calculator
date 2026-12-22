package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WeeklyReport;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MonthlyHealthReportRepository extends JpaRepository<MonthlyHealthReport, UUID> {

    Optional<MonthlyHealthReport> findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status status);

    boolean existsByPeriodFromAndPeriodToAndStatusIn(LocalDate from, LocalDate to,
                                                     Collection<WeeklyReport.Status> statuses);

    List<MonthlyHealthReport> findAllByStatusInOrderByCreatedAtDesc(Collection<WeeklyReport.Status> statuses,
                                                                    org.springframework.data.domain.Pageable page);
}
