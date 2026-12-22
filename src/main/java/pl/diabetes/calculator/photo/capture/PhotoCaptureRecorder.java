package pl.diabetes.calculator.photo.capture;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.photo.AiProperties;
import pl.diabetes.calculator.photo.EstimateAggregator;
import pl.diabetes.calculator.photo.EstimationPrompt;
import pl.diabetes.calculator.photo.ModelEstimate;
import pl.diabetes.calculator.photo.PhotoEstimateResponse;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Saves every photo estimate on the local disk for future benchmarks, when {@code ai.capture-dir} is set. Layout:
 * <pre>
 * images/original/&lt;sha256&gt;.jpg|png   the uploaded files (the same photo sent again is stored once)
 * images/sent/&lt;sha256&gt;.jpg           what the models got after scaling
 * prompts/&lt;sha256&gt;.txt                the system prompt (one file per version)
 * requests.csv                         one row per estimate request
 * model_answers.csv                    one row per model asked in a request
 * confirmed.csv                        what the user finally added to the meal
 * </pre>
 * Best effort: runs in its own thread and never lets a failure reach the estimate.
 */
@Slf4j
@Component
public class PhotoCaptureRecorder {

    static final List<String> REQUEST_HEADER = List.of(
            "timestamp", "request_id", "questions_allowed", "note", "user_text", "prompt_sha", "has_side", "has_label",
            "photo_original", "photo_sent", "photo_original_size", "photo_sent_size", "photo_original_bytes",
            "photo_sent_bytes", "side_original", "side_sent", "side_original_size", "side_sent_size",
            "side_original_bytes", "side_sent_bytes", "label_original", "label_sent", "label_original_size",
            "label_sent_size", "label_original_bytes", "label_sent_bytes", "stage2_reason", "flag", "final_carbs",
            "final_kcal", "final_fat", "final_protein", "requires_extra_confirmation", "questions", "cost_pln",
            "response_message", "ref_carbs", "ref_kcal");
    static final List<String> MODEL_HEADER = List.of(
            "request_id", "model_id", "label", "stage", "effort", "status", "error", "latency_ms", "items", "carbs",
            "kcal", "fat", "protein", "confidence", "remarks", "question", "cost_usd", "raw_answer");
    static final List<String> CONFIRMED_HEADER = List.of(
            "timestamp", "estimate_request_id", "name", "carbs", "kcal", "fat", "protein");

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String[] ROLES = {"photo", "side", "label"};

    private final AiProperties properties;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "photo-capture");
        thread.setDaemon(true);
        return thread;
    });

    public PhotoCaptureRecorder(AiProperties properties) {
        this.properties = properties;
    }

    public boolean enabled() {
        return StringUtils.isNotBlank(properties.getCaptureDir());
    }

    /** Saves the estimate in the background. Does nothing when capturing is off. */
    public void record(CaptureRequest request) {
        if (!enabled()) {
            return;
        }
        executor.execute(() -> {
            try {
                write(request);
            } catch (Throwable e) {
                log.warn("Saving the photo estimate {} for benchmarks failed", request.requestId(), e);
            }
        });
    }

    /** Saves what the user added to the meal after the estimate with this id. */
    public void recordConfirmed(String estimateRequestId, String name, Integer carbs, Integer energy, Integer fat,
                                Integer protein) {
        if (!enabled() || StringUtils.isBlank(estimateRequestId)) {
            return;
        }
        Instant now = Instant.now();
        executor.execute(() -> {
            try {
                Path dir = directory();
                Csv.append(dir.resolve("confirmed.csv"), CONFIRMED_HEADER,
                           List.of(now, estimateRequestId, StringUtils.defaultString(name), nullToEmpty(carbs),
                                   nullToEmpty(energy), nullToEmpty(fat), nullToEmpty(protein)));
            } catch (Throwable e) {
                log.warn("Saving the confirmed meal of estimate {} for benchmarks failed", estimateRequestId, e);
            }
        });
    }

    /** Waits until everything queued so far is written (tests). */
    void flush() throws Exception {
        executor.submit(() -> { }).get();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }

    private Path directory() throws IOException {
        Path dir = Path.of(properties.getCaptureDir());
        Files.createDirectories(dir);
        return dir;
    }

    private void write(CaptureRequest request) throws IOException {
        Path dir = directory();
        String promptSha = sha256(EstimationPrompt.SYSTEM.getBytes(StandardCharsets.UTF_8));
        Path prompt = dir.resolve("prompts").resolve(promptSha + ".txt");
        if (!Files.exists(prompt)) {
            Files.createDirectories(prompt.getParent());
            Files.writeString(prompt, EstimationPrompt.SYSTEM, StandardCharsets.UTF_8);
        }

        List<Object> row = new ArrayList<>();
        row.add(request.time());
        row.add(request.requestId());
        row.add(request.questionsAllowed());
        row.add(request.note());
        row.add(request.userText());
        row.add(promptSha);
        row.add(request.hasSide());
        row.add(request.hasLabel());
        // the roles of the images: meal, then the side photo if any, then (always last) the label photo if any
        for (int role = 0; role < ROLES.length; role++) {
            int index = imageIndex(role, request);
            if (index < 0 || index >= request.originals().size()) {
                for (int i = 0; i < 6; i++) {
                    row.add("");
                }
                continue;
            }
            byte[] original = request.originals().get(index);
            byte[] sent = request.sent().get(index);
            String originalName = store(dir.resolve("images").resolve("original"), original, extension(original));
            String sentName = store(dir.resolve("images").resolve("sent"), sent, "jpg");
            row.add(originalName);
            row.add(sentName);
            row.add(size(original));
            row.add(size(sent));
            row.add(original.length);
            row.add(sent.length);
        }
        PhotoEstimateResponse response = request.response();
        row.add(StringUtils.defaultString(request.escalationReason()));
        row.add(response.flag() == null ? "" : response.flag().name());
        row.add(nullToEmpty(response.carbs()));
        row.add(nullToEmpty(response.energy()));
        row.add(nullToEmpty(response.fat()));
        row.add(nullToEmpty(response.protein()));
        row.add(response.requiresExtraConfirmation());
        row.add(String.join(" | ", response.questions()));
        row.add(nullToEmpty(response.costPln()));
        row.add(response.message());
        row.add(nullToEmpty(request.refCarbs()));
        row.add(nullToEmpty(request.refKcal()));
        Csv.append(dir.resolve("requests.csv"), REQUEST_HEADER, row);

        for (CaptureRequest.Model model : request.models()) {
            Csv.append(dir.resolve("model_answers.csv"), MODEL_HEADER, modelRow(request, model));
        }
    }

    private List<Object> modelRow(CaptureRequest request, CaptureRequest.Model model) throws IOException {
        EstimateAggregator.Outcome outcome = model.outcome();
        ModelEstimate estimate = outcome.estimate();
        List<Object> row = new ArrayList<>();
        row.add(request.requestId());
        row.add(model.modelId());
        row.add(outcome.label());
        row.add(model.stage());
        row.add(properties.getModels().stream()
                          .filter(configured -> StringUtils.equals(configured.getModel(), model.modelId()))
                          .map(AiProperties.Model::getEffort)
                          .findFirst()
                          .orElse(""));
        row.add(estimate != null ? "ok" : "error");
        row.add(StringUtils.defaultString(outcome.error()));
        row.add(model.latencyMs());
        if (estimate == null) {
            for (int i = 0; i < 8; i++) {
                row.add("");
            }
            row.add(nullToEmpty(outcome.failedCostUsd()));
        } else {
            List<Map<String, Object>> items = new ArrayList<>();
            for (ModelEstimate.Item item : estimate.items()) {
                Map<String, Object> json = new LinkedHashMap<>();
                json.put("name", item.name());
                json.put("weightGrams", item.weightGrams());
                json.put("carbs", item.carbs());
                json.put("fat", item.fat());
                json.put("protein", item.protein());
                json.put("kcal", item.energy());
                items.add(json);
            }
            row.add(MAPPER.writeValueAsString(items));
            row.add(estimate.carbs());
            row.add(estimate.energy());
            row.add(estimate.fat());
            row.add(estimate.protein());
            row.add(estimate.confidence().name().toLowerCase());
            row.add(estimate.remarks());
            row.add(estimate.question());
            row.add(nullToEmpty(estimate.costUsd()));
        }
        row.add(StringUtils.defaultString(outcome.rawAnswer()));
        return row;
    }

    /** Position of the image of this role (0 meal, 1 side, 2 label) in the images, -1 when the request has none. */
    private static int imageIndex(int role, CaptureRequest request) {
        return switch (role) {
            case 0 -> 0;
            case 1 -> request.hasSide() ? 1 : -1;
            default -> request.hasLabel() ? request.originals().size() - 1 : -1;
        };
    }

    /** Writes the file named after its hash unless it exists; returns the name relative to the data directory. */
    private static String store(Path directory, byte[] bytes, String extension) throws IOException {
        String name = sha256(bytes) + "." + extension;
        Path file = directory.resolve(name);
        if (!Files.exists(file)) {
            Files.createDirectories(directory);
            Files.write(file, bytes);
        }
        return directory.getParent().getFileName() + "/" + directory.getFileName() + "/" + name;
    }

    private static String extension(byte[] bytes) {
        boolean png = bytes.length > 4 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
                && bytes[3] == 'G';
        return png ? "png" : "jpg";
    }

    private static String size(byte[] bytes) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            return image == null ? "" : image.getWidth() + "x" + image.getHeight();
        } catch (IOException e) {
            return "";
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object nullToEmpty(Object value) {
        return value == null ? "" : value;
    }
}
