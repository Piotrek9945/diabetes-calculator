package pl.diabetes.calculator.report;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.SupplementDecision;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.health.PastRecommendation;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.repository.SupplementDecisionRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** The latest monthly report's supplement recommendations with the user's decisions, for the web page. */
@Service
@RequiredArgsConstructor
public class SupplementRecommendationService {

    private final MonthlyHealthReportRepository monthlyRepository;
    private final SupplementDecisionRepository decisionRepository;

    public record Recommendations(UUID reportId, String periodFrom, String periodTo, List<Item> items) {
    }

    public record Item(String name, String nutrient, String status, String form, String productExamples,
                       Double dailyAmount, String amountUnit, String routine, String duration, String whyImportant,
                       Decision decision, String blockedReason) {
    }

    public record Decision(String decision, String reason, String date) {
    }

    /** Empty when there is no sent monthly report or it has no supplement items. */
    public Optional<Recommendations> latest() {
        Optional<MonthlyHealthReport> report = monthlyRepository.findFirstByStatusOrderByCreatedAtDesc(
                WeeklyReport.Status.SENT);
        if (report.isEmpty()) {
            return Optional.empty();
        }
        MonthlyHealthReport r = report.get();
        List<PastRecommendation> items = PastRecommendation.of(r);
        if (items.isEmpty()) {
            return Optional.empty();
        }
        List<SupplementDecision> decisions = decisionRepository.findAllByReportId(r.getId());
        return Optional.of(new Recommendations(r.getId(), str(r.getPeriodFrom()), str(r.getPeriodTo()),
                                               items.stream()
                                                    .map(p -> item(p, decisions))
                                                    .toList()));
    }

    /** The nutrient of a recommendation of the given report. */
    public Optional<String> nutrientOf(UUID reportId, String name) {
        return monthlyRepository.findById(reportId)
                                .stream()
                                .flatMap(r -> PastRecommendation.of(r)
                                                                .stream())
                                .filter(p -> p.name()
                                              .equalsIgnoreCase(name))
                                .map(PastRecommendation::nutrient)
                                .findFirst();
    }

    private static Item item(PastRecommendation p, List<SupplementDecision> decisions) {
        SupplementDecision d = decisions.stream()
                                        .filter(x -> Objects.equals(x.getReportId(), p.reportId())
                                                && p.name()
                                                    .equalsIgnoreCase(x.getRecommendationName()))
                                        .findFirst()
                                        .orElse(null);
        // a blocked dose is not shown: the page shows the reason instead
        return new Item(p.name(), p.nutrient(), p.status(), p.form(), p.productExamples(),
                        p.blocked() ? null : p.dailyAmount(), p.blocked() ? null : p.amountUnit(), p.routine(),
                        p.duration(), p.whyImportant(),
                        d == null ? null : new Decision(d.getDecision(), d.getReason(), str(d.getDate())),
                        p.blockedReason());
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
