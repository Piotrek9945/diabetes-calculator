package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.WeeklyReport;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WeeklyReportRepository extends JpaRepository<WeeklyReport, UUID> {

    boolean existsByReportDateAndStatusIn(LocalDate reportDate, Collection<WeeklyReport.Status> statuses);

    List<WeeklyReport> findTop4ByStatusInOrderByCreatedAtDesc(Collection<WeeklyReport.Status> statuses);

    /** The report agent's history: dedupe by date afterwards (manual reruns of one day). */
    List<WeeklyReport> findTop16ByStatusInOrderByCreatedAtDesc(Collection<WeeklyReport.Status> statuses);

    Optional<WeeklyReport> findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status status);

    /** Reports dated {@code from}..{@code to} (inclusive), oldest first: the weekly reports of a monthly report. */
    List<WeeklyReport> findAllByReportDateBetweenAndStatusInOrderByReportDateAsc(LocalDate from, LocalDate to,
                                                                                Collection<WeeklyReport.Status> statuses);
}
