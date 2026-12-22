package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

/**
 * One check after a big meal (table {@code meal_follow_up}, {@code scheduler.MealFollowUp}, AD-23): its inputs and
 * whether it asked for an extra dose. Every check is logged, also the ones that sent nothing, so the rule can be
 * replayed and tuned. Doses in IU, glucose in mg/dl.
 */
@Entity
@Table(name = "meal_follow_up")
@Data
public class MealFollowUpCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    private Instant createdAt;
    /** The newest food of the meal the check follows. */
    private Instant mealAt;
    private Integer bg;
    private Double delta15;
    private Integer rise30;
    /** Lowest reading within {@code meal-follow-up.no-low-within}. */
    private Integer lowestBg;
    private Double eventualBg;
    private Double insulinReq;
    /** The balance's carbs in action, g. */
    private Double carbsInAction;
    /** The calculator's dose now (before the loop's insulinReq caps it). */
    private Double proposedDose;
    /** The dose sent, 0 when nothing was sent. */
    private Double dose;
    private Boolean notified;
    /** {@code wysłano}, or why not. */
    private String decision;
}
