package pl.diabetes.calculator.model.entity;

import jakarta.persistence.*;
import lombok.Data;
import pl.diabetes.calculator.model.ProfileEntity;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table
@Data
public class ProfileNote {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    private String date = new DateTime(LocalDateTime.now()).toDateTimeString();
    private String note;
    @Embedded
    private ProfileEntity profile;
}
