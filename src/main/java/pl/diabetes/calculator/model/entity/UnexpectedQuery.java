package pl.diabetes.calculator.model.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table
@Data
public class UnexpectedQuery {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    private String query;
    private LocalDateTime date = LocalDateTime.now();

    public UnexpectedQuery(String query) {
        this.query = query;
    }

    public UnexpectedQuery() {
    }
}
