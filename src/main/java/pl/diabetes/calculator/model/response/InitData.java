package pl.diabetes.calculator.model.response;

import lombok.Data;
import pl.diabetes.calculator.model.entity.ProfileNote;

import java.util.ArrayList;
import java.util.List;

@Data
public class InitData {

    private final List<DayStatistic> dayStatistics = new ArrayList<>();
    private final List<ProfileNote> profileNotes = new ArrayList<>();
    /** Set when the day statistics could not be read from Nightscout; the profile notes still come. */
    private String statisticsError;
}
