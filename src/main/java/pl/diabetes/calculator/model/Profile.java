package pl.diabetes.calculator.model;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class Profile {

    private Double dia;
    private List<TimeValue> insulinCarbRatio;
    private Double insulinSensitivityRatio;

    private List<TimeValue> basal;

    private Integer lowerTarget;
    private Integer upperTarget;

    public Double getCurrentInsulinCarbRatio() {
        return getCurrentValue(insulinCarbRatio);
    }

    public Double getCurrentBasal() {
        return getCurrentValue(basal);
    }

    private Double getCurrentValue(List<TimeValue> timeValues) {
        TimeValue before = timeValues.get(0);
        LocalDateTime now = LocalDateTime.now();
        for (TimeValue timeValue : timeValues) {
            LocalDateTime value = parseTimeValue(timeValue);
            if (value.isBefore(now)) {
                before = timeValue;
            } else {
                return before.getValue();
            }
        }
        return before.getValue();
    }

    private LocalDateTime parseTimeValue(TimeValue timeValue) {
        String time = timeValue.getTime();
        int hour = Integer.parseInt(time.substring(0, 2));
        int minute = Integer.parseInt(time.substring(3, 5));
        LocalDateTime now = LocalDateTime.now();
        return LocalDateTime.of(now.getYear(), now.getMonth(), now.getDayOfMonth(), hour, minute, 0);
    }
}
