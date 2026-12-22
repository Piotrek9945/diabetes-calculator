package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One period of an AndroidAPS automation being switched on ("Automatyzacje"). AAPS does not send its automations to
 * Nightscout, so the user enters them: a name and the rule in words (condition → action). A change of the rule ends
 * the period and starts a new one, so the history keeps every version, as for {@link Supplement}.
 */
@Entity
@Table
@Data
public class Automation {

    private static final int RULE_LENGTH = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    private String name;
    /** The rule in words, e.g. "gdy BG &lt; 80 i spada → cel 120 mg/dl na 30 min". */
    @jakarta.persistence.Column(length = RULE_LENGTH)
    private String rule;
    private LocalDate since;
    /** Last day switched on; null while active. */
    private LocalDate until;
    private boolean active = true;
    private String note;
    private Instant createdAt = Instant.now();

    /** Switched on now. */
    public boolean activeNow() {
        return active && until == null;
    }
}
