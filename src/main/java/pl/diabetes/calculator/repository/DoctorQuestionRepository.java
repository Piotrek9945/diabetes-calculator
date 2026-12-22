package pl.diabetes.calculator.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pl.diabetes.calculator.model.entity.DoctorQuestion;

import java.util.List;
import java.util.UUID;

@Repository
public interface DoctorQuestionRepository extends JpaRepository<DoctorQuestion, UUID> {

    List<DoctorQuestion> findAllByOrderByCreatedAtDesc();
}
