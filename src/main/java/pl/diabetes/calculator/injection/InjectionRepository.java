package pl.diabetes.calculator.injection;


import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface InjectionRepository extends JpaRepository<Injection, UUID> {
    List<Injection> findAllByOrderByDateDesc();

    List<Injection> findAllByDateAfterOrderByDateAsc(LocalDateTime after);
}
