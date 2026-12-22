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

/** One generated monthly health report ("Przegląd zdrowia"); one sent report per period. */
@Entity
@Table
@Data
public class MonthlyHealthReport {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    /** Period covered, local dates inclusive (a calendar month, or the last 30 days for a manual run). */
    private LocalDate periodFrom;
    private LocalDate periodTo;
    private Instant createdAt = Instant.now();
    @Enumerated(EnumType.STRING)
    private WeeklyReport.Status status;
    /** The numbers computed in Java ({@code HealthSummary}). */
    @Column(columnDefinition = "text")
    private String summaryJson;
    /** The agent's answer ({@code HealthAnalysis}). */
    @Column(columnDefinition = "text")
    private String analysisJson;
    @Column(columnDefinition = "text")
    private String error;
    private Double costUsd;
    /** The agent's first message (data and task), so a run can be checked and replayed later; null without AI. */
    @Column(columnDefinition = "text")
    private String firstMessage;
    /** The user's answers to the report's questions ({@code [{question, answer}]}), from the web tile. */
    @Column(columnDefinition = "text")
    private String answersJson;
    private Instant answeredAt;
}
