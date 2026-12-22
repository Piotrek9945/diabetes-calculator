package pl.diabetes.calculator.report.health;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Codes of the wellbeing check-in with their Polish labels (the web app has the same list). Distress sources follow
 * the T1-DDAS domains.
 */
public final class WellbeingCodes {

    public static final Map<String, String> DISTRESS = new LinkedHashMap<>();
    public static final Map<String, String> TAGS = new LinkedHashMap<>();

    static {
        DISTRESS.put("HYPO", "strach przed niedocukrzeniem");
        DISTRESS.put("POWERLESS", "poczucie bezsilności / wyczerpania cukrzycą");
        DISTRESS.put("MANAGEMENT", "zmęczenie liczeniem i pilnowaniem");
        DISTRESS.put("EATING", "jedzenie (myśli o jedzeniu, ograniczanie, poczucie winy)");
        DISTRESS.put("TECH", "sprzęt (pompa, sensor, pętla)");
        DISTRESS.put("DOCTORS", "lekarze / opieka");
        DISTRESS.put("PEOPLE", "bliscy i znajomi (komentarze, brak zrozumienia)");

        TAGS.put("SICK", "choroba / infekcja");
        TAGS.put("TRAVEL", "podróż");
        TAGS.put("WORKLOAD", "dużo pracy / terminy");
        TAGS.put("POOR_SLEEP", "złe noce");
        TAGS.put("ALCOHOL", "alkohol / impreza");
        TAGS.put("PAIN", "ból");
        TAGS.put("PERSONAL", "problemy osobiste");
        TAGS.put("REST", "urlop / odpoczynek");
    }

    private WellbeingCodes() {
    }

    /** Labels of the codes in their order; unknown codes as they are. */
    public static List<String> labels(List<String> codes, Map<String, String> map) {
        return codes == null ? List.of() : codes.stream()
                                                .map(c -> map.getOrDefault(c, c))
                                                .toList();
    }
}
