package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

/** A free-text question to ask the doctor at the next visit ("Pytania do lekarza"). Not tied to a profile. */
@Entity
@Table
@Data
public class DoctorQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    @Column(length = 2000, nullable = false)
    private String question;
    private Instant createdAt = Instant.now();
    private Instant updatedAt;
}
