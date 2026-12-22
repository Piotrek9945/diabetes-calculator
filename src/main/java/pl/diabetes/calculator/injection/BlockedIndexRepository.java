package pl.diabetes.calculator.injection;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Repository
public interface BlockedIndexRepository extends JpaRepository<BlockedIndex, UUID> {
    List<BlockedIndex> findAllByArea(Area area);

    boolean existsByAreaAndSiteIndex(Area area, int siteIndex);

    @Transactional
    void deleteByAreaAndSiteIndex(Area area, int siteIndex);
}
