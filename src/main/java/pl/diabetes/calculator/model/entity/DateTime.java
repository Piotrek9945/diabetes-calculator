package pl.diabetes.calculator.model.entity;

import lombok.Data;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Data
public class DateTime {

    private Integer year;
    private Integer month;
    private Integer day;
    private Integer hour;
    private Integer minute;
    private Integer second;
    private LocalDateTime dateTime;

    public DateTime(LocalDateTime dateTime) {
        this.year = dateTime.getYear();
        this.month = dateTime.getMonthValue();
        this.day = dateTime.getDayOfMonth();
        this.hour = dateTime.getHour();
        this.minute = dateTime.getMinute();
        this.second = dateTime.getSecond();
        this.dateTime = dateTime;
    }

    public String toDateString() {
        return dateTime.format(DateTimeFormatter.ISO_LOCAL_DATE);
    }

    public String toDateTimeString() {
        return "%s-%02d-%02d %02d:%02d:%02d".formatted(year, month, day, hour, minute, second);
    }
}
