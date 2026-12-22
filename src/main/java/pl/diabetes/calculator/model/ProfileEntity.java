package pl.diabetes.calculator.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Embeddable;
import lombok.Data;
import lombok.SneakyThrows;

@Data
@Embeddable
public class ProfileEntity {

    private Double dia;
    private String insulinCarbRatio;
    private Double insulinSensitivityRatio;

    private String basal;

    private Integer lowerTarget;
    private Integer upperTarget;

    @SneakyThrows
    public ProfileEntity(Profile profile) {
        this.dia = profile.getDia();
        this.insulinCarbRatio = new ObjectMapper().writer()
                                                  .writeValueAsString(profile.getInsulinCarbRatio());
        this.insulinSensitivityRatio = profile.getInsulinSensitivityRatio();

        this.basal = new ObjectMapper().writer()
                                       .writeValueAsString(profile.getBasal());

        this.lowerTarget = profile.getLowerTarget();
        this.upperTarget = profile.getUpperTarget();
    }

    public ProfileEntity() {
    }
}
