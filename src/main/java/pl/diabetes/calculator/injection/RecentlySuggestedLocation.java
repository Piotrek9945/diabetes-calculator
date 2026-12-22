package pl.diabetes.calculator.injection;


import java.time.LocalDateTime;

public record RecentlySuggestedLocation(Area area, Integer index, LocalDateTime dateTime) {
}
