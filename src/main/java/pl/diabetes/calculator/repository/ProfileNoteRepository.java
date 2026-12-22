package pl.diabetes.calculator.repository;


import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.ProfileNote;

import java.util.UUID;

@Repository
public interface ProfileNoteRepository extends JpaRepository<ProfileNote, UUID> {
}
