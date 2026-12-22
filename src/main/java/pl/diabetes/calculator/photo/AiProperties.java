package pl.diabetes.calculator.photo;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings of the meal photo estimation ({@code ai.*} in application.yml). API keys come from environment variables
 * ({@code ANTHROPIC_API_KEY}, {@code GEMINI_API_KEY}); they are never stored in the repository.
 */
@Data
@Component
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    /**
     * Złoty per US dollar for the cost shown with each estimate: NBP average rate, table 235/A/NBP/2026 of 2026-12-03.
     * A fixed constant on purpose (the cost is only an estimate); update it by hand when the rate moves a lot.
     */
    public static final double USD_TO_PLN = 4.1002;

    /** Time limit for one model's answer. */
    private int timeoutSeconds = 45;
    /**
     * Time limit for one model's answer in the text food lookup ("Dodaj posiłek" with a food not in the DB). Short:
     * Home Assistant waits for the reply.
     */
    private int foodLookupTimeoutSeconds = 12;
    /** Above this total carbs (g) the user must confirm twice. */
    private int maxCarbs = 150;
    /** Above this total energy (kcal) the user must confirm twice. */
    private int maxEnergy = 2000;
    /** Photos with a shorter side below this are rejected as too low quality. */
    private int minImageShortSide = 768;
    /** Photos are scaled down so the longer side is at most this (larger only costs more tokens). */
    private int maxImageLongSide = 1568;
    /** Differences up to this many grams of carbs always count as agreement (small meals). */
    private int carbsAbsoluteTolerance = 5;
    /** Differences up to this many kcal always count as agreement (small meals). */
    private int energyAbsoluteTolerance = 50;
    /** Spread (largest |value / mean - 1| of the models) up to this percent is green. */
    private int greenMaxPercent = 15;
    /** Spread up to this percent is yellow, above it red. */
    private int yellowMaxPercent = 30;

    /**
     * Directory where every photo estimate is saved for future benchmarks (images, prompt, CSV files, see
     * {@code photo.capture}). Empty = nothing is saved.
     */
    private String captureDir = "";

    private String anthropicApiKey;
    private String geminiApiKey;
    private String geminiBaseUrl = "https://generativelanguage.googleapis.com";

    private List<Model> models = new ArrayList<>();

    @Data
    public static class Model {
        /** {@code claude} or {@code gemini}. */
        private String provider;
        /** API model id, e.g. {@code claude-opus-5-5}. */
        private String model;
        /** Name shown to the user, e.g. {@code Claude}. */
        private String label;
        /** Reasoning depth: {@code low}, {@code medium} or {@code high}. Lower is cheaper and faster. */
        private String effort = "low";
        private boolean enabled = true;
        /**
         * Asked only when the other (first-stage) models disagree on carbs, fewer than two of them answered or one of
         * them reports low confidence; then
         * the answer is the mean of all models that answered. Saves the cost of the stronger models on easy photos.
         */
        private boolean escalation = false;
        /** List price in USD per million input tokens (0 = unknown, no cost shown for this model). */
        private double inputUsdPerMtok;
        /** List price in USD per million output tokens (for Gemini including its thinking tokens). */
        private double outputUsdPerMtok;

        /** Cost of one call in USD from its token counts; null when this model has no price. */
        public Double costUsd(long inputTokens, long outputTokens) {
            if (inputUsdPerMtok <= 0 && outputUsdPerMtok <= 0) {
                return null;
            }
            return (inputTokens * inputUsdPerMtok + outputTokens * outputUsdPerMtok) / 1_000_000;
        }
    }
}
