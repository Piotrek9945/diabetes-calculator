package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One generated weekly glucose report. The agent reads earlier reports to follow up on its own suggestions.
 */
@Entity
@Table
@Data
public class WeeklyReport {

    public enum Status {
        /** Sent with the AI analysis. */
        SENT,
        /** Sent with statistics only, the AI part failed. */
        SENT_WITHOUT_AI,
        FAILED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    private Instant periodStart;
    private Instant periodEnd;
    /** Local date of the Sunday the report covers; one sent report per date. */
    private LocalDate reportDate;
    private Instant createdAt = Instant.now();
    @Enumerated(EnumType.STRING)
    private Status status;
    @Column(columnDefinition = "text")
    private String metricsJson;
    @Column(columnDefinition = "text")
    private String analysisJson;
    @Column(columnDefinition = "text")
    private String error;
    private Double costUsd;
    /** The agent's first message (data and task), so a run can be checked and replayed later; null without AI. */
    @Column(columnDefinition = "text")
    private String firstMessage;
    /** The user's answers to {@code questionsForUser}: JSON list of {question, answer}. */
    @Column(columnDefinition = "text")
    private String answersJson;
    private Instant answeredAt;
}
