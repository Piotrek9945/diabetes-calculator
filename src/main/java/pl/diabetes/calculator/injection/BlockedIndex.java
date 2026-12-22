package pl.diabetes.calculator.injection;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/** A site index the owner excluded from drawing in one area (set from the web "Blokada miejsc wkłuć"). */
@Entity
@Table(name = "blocked_site", uniqueConstraints = @UniqueConstraint(columnNames = {"area", "siteIndex"}))
@Data
@NoArgsConstructor
public class BlockedIndex {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    @Enumerated(EnumType.STRING)
    private Area area;
    private int siteIndex;

    public BlockedIndex(Area area, int siteIndex) {
        this.area = area;
        this.siteIndex = siteIndex;
    }
}
