package pl.diabetes.calculator.model.entity;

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
 * A lab result or check-up (HbA1c, blood pressure, eye exam...), read by the weekly report for complication risk.
 * A {@link HealthRecordType#CUSTOM} test outside the catalog has a {@link #name} and a number or a {@link #textValue}.
 */
@Entity
@Table
@Data
public class HealthRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    @Enumerated(EnumType.STRING)
    private HealthRecordType type;
    /** null for exams without a number (eye, foot). */
    private Double value;
    private String unit;
    private LocalDate date;
    /**
     * Part of the day (rano, dzień, wieczór, noc) a blood pressure reading was entered in; null for other types and
     * older records.
     */
    private String partOfDay;
    private String note;
    /** Name of a {@link HealthRecordType#CUSTOM} test (e.g. "kolor moczu"); null for catalog types. */
    private String name;
    /** Text result of a {@link HealthRecordType#CUSTOM} test (e.g. "słomkowy"); null when the result is a number. */
    private String textValue;
    /**
     * "&gt;" or "&lt;" when the lab gave only a bound (eGFR "&gt;90", UACR "&lt;3"): {@link #value} is the bound. Null
     * for an exact result.
     */
    private String qualifier;
    /** When the result was entered; null for results entered before this column existed. */
    private Instant createdAt;

    /** "&gt;90" for a bound, "6.8" for an exact value, null without a value. */
    public String valueText() {
        if (value == null) {
            return null;
        }
        String number = value == Math.rint(value) && Math.abs(value) < 1e15 ? String.valueOf(value.longValue())
                : String.valueOf(value);
        return qualifier == null ? number : qualifier + number;
    }

    /** The type's label, or the user's name for a custom test. */
    public String displayLabel() {
        if (type == HealthRecordType.CUSTOM && name != null && !name.isBlank()) {
            return name;
        }
        return type == null ? null : type.getLabel();
    }
}
