package pl.diabetes.calculator.report.data;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One AndroidAPS loop run as uploaded to Nightscout {@code devicestatus} ({@code openaps.suggested},
 * {@code openaps.iob}, {@code pump.status}): the autosens ratio, the sensitivity the loop really used, insulin and
 * carbs on board and the deviation. With Dynamic ISF on, {@code variable_sens} is the ISF of that run; otherwise the
 * ISF is read from the {@code reason} text ({@code "ISF: 50"} or {@code "ISF: 50→45"}, the last number wins).
 * Deviation and BGI also come from the reason ({@code "Dev: -5, BGI: -0,3"}). Fields AAPS did not send are null.
 * <p>
 * A document without a loop result but with a pump status (e.g. "Pętla wstrzymana") is kept as a status-only state:
 * {@link #isLoopRun()} is false and only {@code pumpStatus} is set.
 *
 * @param sensitivityRatio autosens ratio (SENS% in AAPS): above 1 = more insulin needed (resistance), below 1 = more
 *                         sensitive
 * @param variableSens     Dynamic ISF value in mg/dl/U (VSENS), null when Dynamic ISF is off
 * @param isf              ISF the run used (variable_sens if present, else from the reason)
 * @param carbRatio        IC from the reason, if present
 * @param iob              insulin on board, U
 * @param basalIob         basal part of the IOB, U; negative = the loop delivered less than the profile basal
 * @param activity         insulin activity, U/min (oref)
 * @param cob              carbs on board, g
 * @param deviation        glucose change not explained by insulin, mg/dl per 5 min (positive during carb absorption)
 * @param bgi              glucose change expected from insulin activity, mg/dl per 5 min
 * @param eventualBg       the loop's eventual glucose prediction, mg/dl
 * @param insulinReq       insulin the loop thought was missing, U
 * @param pumpStatus       AAPS loop/pump status text ("Zamknięta pętla", "Pętla wstrzymana", "Pompa odłączona", ...)
 * @param isfForCarbs      the ISF the AAPS bolus wizard and COB use ({@code isfMgdlForCarbs}): the average Dynamic ISF
 *                         of the last 24 h, or the profile ISF; mg/dl/U, null when not sent
 */
public record LoopState(long time, Double sensitivityRatio, Double variableSens, Double isf, Double carbRatio,
                        Double targetBg, Double iob, Double basalIob, Double activity, Double cob, Double deviation,
                        Double bgi, Double eventualBg, Double insulinReq, String pumpStatus, Double isfForCarbs) {

    /** AAPS status of a running closed loop (Polish UI language). */
    public static final String CLOSED_LOOP = "Zamknięta pętla";

    private static final String NUMBER = "(-?[0-9]+(?:[.,][0-9]+)?)";
    private static final Pattern ISF = Pattern.compile("ISF:\\s*([0-9]+(?:[.,][0-9]+)?)(?:\\s*(?:→|->)\\s*([0-9]+(?:[.,][0-9]+)?))?");
    private static final Pattern CR = Pattern.compile("CR:\\s*([0-9]+(?:[.,][0-9]+)?)");
    private static final Pattern DEV = Pattern.compile("Dev:\\s*" + NUMBER);
    private static final Pattern BGI = Pattern.compile("BGI:\\s*" + NUMBER);

    /** Fields of {@code devicestatus} the report reads (Nightscout API v3 {@code fields}). */
    public static final String FIELDS = String.join(",", "date", "openaps.suggested.sensitivityRatio",
                                                    "openaps.suggested.variable_sens", "openaps.suggested.reason",
                                                    "openaps.suggested.targetBG", "openaps.suggested.timestamp",
                                                    "openaps.suggested.COB", "openaps.suggested.IOB",
                                                    "openaps.suggested.eventualBG", "openaps.suggested.insulinReq",
                                                    "openaps.suggested.isfMgdlForCarbs",
                                                    "openaps.iob.iob", "openaps.iob.basaliob", "openaps.iob.activity",
                                                    "pump.status.status");

    /** Without the ISF for carbs. */
    public LoopState(long time, Double sensitivityRatio, Double variableSens, Double isf, Double carbRatio,
                     Double targetBg, Double iob, Double basalIob, Double activity, Double cob, Double deviation,
                     Double bgi, Double eventualBg, Double insulinReq, String pumpStatus) {
        this(time, sensitivityRatio, variableSens, isf, carbRatio, targetBg, iob, basalIob, activity, cob, deviation,
             bgi, eventualBg, insulinReq, pumpStatus, null);
    }

    /** A state with only the sensitivity fields (tests, older callers). */
    public LoopState(long time, Double sensitivityRatio, Double variableSens, Double isf, Double carbRatio,
                     Double targetBg) {
        this(time, sensitivityRatio, variableSens, isf, carbRatio, targetBg, null, null, null, null, null, null, null,
             null, null);
    }

    /** True for a loop run (not a status-only document). */
    public boolean isLoopRun() {
        return sensitivityRatio != null || isf != null || iob != null || cob != null || deviation != null;
    }

    /** Insulin activity in U/h, null when not sent. */
    public Double activityPerHour() {
        return activity == null ? null : activity * 60;
    }

    /**
     * No carbs on board and less than 0.5 U of non-basal (bolus/SMB) insulin: the loop's view of a fasting moment,
     * where deviation and basal IOB say something about the basal.
     */
    public boolean fasting() {
        return iob != null && basalIob != null && (cob == null || cob <= 0) && iob - basalIob < 0.5;
    }

    /** @return null when the document has neither a loop result nor a pump status */
    public static LoopState parse(JsonNode doc) {
        String status = text(doc.path("pump")
                                .path("status")
                                .path("status"));
        JsonNode s = doc.path("openaps")
                        .path("suggested");
        if (!s.isObject()) {
            return status == null || !doc.path("date")
                                         .isNumber() ? null
                    : new LoopState(doc.path("date")
                                       .asLong(), null, null, null, null, null, null, null, null, null, null, null,
                                    null, null, status);
        }
        Long time = time(s.path("timestamp"), doc.path("date"));
        if (time == null) {
            return null;
        }
        Double ratio = number(s.path("sensitivityRatio"));
        Double variable = number(s.path("variable_sens"));
        String reason = s.path("reason")
                         .asText("");
        Double reasonIsf = null;
        Matcher m = ISF.matcher(reason);
        if (m.find()) {
            reasonIsf = decimal(m.group(2) != null ? m.group(2) : m.group(1));
        }
        Double carbRatio = find(CR, reason);
        Double isf = variable != null ? variable : reasonIsf;
        JsonNode iobNode = doc.path("openaps")
                              .path("iob");
        Double iob = number(iobNode.path("iob"));
        if (iob == null) {
            iob = number(s.path("IOB"));
        }
        LoopState state = new LoopState(time, ratio, variable, isf, carbRatio, number(s.path("targetBG")), iob,
                                        number(iobNode.path("basaliob")), number(iobNode.path("activity")),
                                        number(s.path("COB")), find(DEV, reason), find(BGI, reason),
                                        number(s.path("eventualBG")), number(s.path("insulinReq")), status,
                                        number(s.path("isfMgdlForCarbs")));
        return state.isLoopRun() || status != null ? state : null;
    }

    /**
     * Sorted by time, one state per time. AAPS uploads one loop run twice (before and after the pump enacted it, with
     * the same {@code suggested.timestamp}); the later upload is kept.
     */
    public static List<LoopState> distinctByTime(List<LoopState> states) {
        List<LoopState> sorted = new ArrayList<>(states);
        sorted.sort(Comparator.comparingLong(LoopState::time));
        List<LoopState> result = new ArrayList<>();
        for (LoopState s : sorted) {
            if (!result.isEmpty() && result.get(result.size() - 1)
                                           .time() == s.time()) {
                result.set(result.size() - 1, s);
            } else {
                result.add(s);
            }
        }
        return result;
    }

    private static Double find(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? decimal(m.group(1)) : null;
    }

    private static String text(JsonNode node) {
        return node.isTextual() && !node.asText()
                                        .isBlank() ? node.asText() : null;
    }

    private static Long time(JsonNode timestamp, JsonNode date) {
        if (timestamp.isTextual()) {
            try {
                return Instant.parse(timestamp.asText())
                              .toEpochMilli();
            } catch (RuntimeException ignored) {
                // fall back to the document date
            }
        }
        if (timestamp.isNumber()) {
            return timestamp.asLong();
        }
        return date.isNumber() ? date.asLong() : null;
    }

    private static Double number(JsonNode node) {
        if (node.isNumber()) {
            double v = node.asDouble();
            return Double.isFinite(v) ? v : null;
        }
        if (node.isTextual()) {
            return decimal(node.asText());
        }
        return null;
    }

    private static Double decimal(String text) {
        try {
            double v = Double.parseDouble(text.trim()
                                              .replace(',', '.'));
            return Double.isFinite(v) ? v : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
