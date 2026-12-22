package pl.diabetes.calculator.report;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Settings of the weekly glucose report ({@code report.*} in application.yml). The mail password and the API key come
 * only from environment variables of the Tomcat process.
 */
@Data
@Component
@ConfigurationProperties(prefix = "report")
public class ReportProperties {

    /** Master switch of the Sunday job. */
    private boolean enabled = true;
    /** Switch of the monthly health report (first Sunday of the month, 19:00). */
    private boolean monthlyEnabled = true;
    /** AI limits of the monthly report (it writes more text than the weekly one). */
    private Monthly monthly = new Monthly();
    private String mailTo;
    /** Sender address; empty = {@code spring.mail.username}. */
    private String mailFrom;
    private String zone = "Europe/Warsaw";
    /** Days of history read for meal, food and factor analysis. */
    private int historyDays = 90;

    private String model = "claude-opus-5-5";
    /** {@code low}, {@code medium}, {@code high}, {@code xhigh} or {@code max}. */
    private String effort = "high";
    /** Model calls per report; the last one is asked to answer without tools. */
    private int maxTurns = 15;
    private long maxTokens = 20000;
    private int timeoutSeconds = 600;
    /** USD per million tokens (Claude Opus 5.5 list prices, checked 2026-12-04). */
    private double inputUsdPerMtok = 4.00;
    private double outputUsdPerMtok = 20.00;
    private double cacheWriteUsdPerMtok = 5.00;
    private double cacheReadUsdPerMtok = 0.20;

    /** Public repository of this calculator; the monthly agent may read its code. Empty = not offered. */
    private String calculatorSourceUrl = "https://github.com/Piotrek9945/diabetes-calculator";
    /** AndroidAPS version of the loop; the agent may read the AAPS source code of this tag on GitHub. */
    private String aapsVersion = "4.0.0";
    /** GitHub "latest release" of AndroidAPS, checked by the weekly report; empty = no check. */
    private String aapsReleaseUrl = "https://api.github.com/repos/nightscout/AndroidAPS/releases/latest";

    /** Days of AAPS loop results (devicestatus: autosens, Dynamic ISF) read for the report. */
    private int loopDays = 28;

    private Patient patient = new Patient();

    /**
     * AndroidAPS preferences that Nightscout does not store, keyed by the AAPS 4.0.0 preference names (e.g.
     * {@code ApsSmbMaxIob: 30}); described for the agent by {@link AapsSettings}. Empty value = unknown.
     */
    private Map<String, String> aaps = new LinkedHashMap<>();

    /** A copy with the monthly report's AI settings, for its {@code AgentLoop}. */
    public ReportProperties forMonthly() {
        ReportProperties copy = new ReportProperties();
        org.springframework.beans.BeanUtils.copyProperties(this, copy);
        copy.setEffort(monthly.getEffort());
        copy.setMaxTokens(monthly.getMaxTokens());
        copy.setMaxTurns(monthly.getMaxTurns());
        copy.setTimeoutSeconds(monthly.getTimeoutSeconds());
        return copy;
    }

    @Data
    public static class Monthly {
        private String effort = "high";
        private long maxTokens = 64000;
        private int maxTurns = 20;
        private int timeoutSeconds = 900;
        /** Weekly reports the monthly agent reads: the ones dated in the last N weeks up to the period end. */
        private int weeklyHistoryWeeks = 12;
        /** Earlier monthly reports the agent reads (newest first). */
        private int previousMonthly = 12;
    }

    public ZoneId zoneId() {
        return ZoneId.of(zone);
    }

    /** Facts about the patient that do not change from week to week (complication risk context). */
    @Data
    public static class Patient {
        private Integer birthYear;
        private Integer diagnosisYear;
        /** null = unknown. */
        private Boolean smoker;
        /** e.g. {@code typ 1}. */
        private String diabetesType = "typ 1";
        /** Diagnosed other conditions in Polish, e.g. {@code nadciśnienie tętnicze}. */
        private List<String> conditions = new ArrayList<>();
        /** Height for BMI in the monthly report, hard-coded to the owner's 175 cm in application.yml; null = no BMI. */
        private Integer heightCm;
        /** e.g. {@code mężczyzna}; the body and blood pressure thresholds of the monthly report are for men. */
        private String sex = "mężczyzna";

        public boolean hasCondition(String stem) {
            return conditions != null && conditions.stream()
                                                   .anyMatch(c -> c != null && c.toLowerCase()
                                                                                .contains(stem));
        }
    }
}
