package pl.diabetes.calculator.photo.capture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.diabetes.calculator.photo.AiProperties;
import pl.diabetes.calculator.photo.EstimateAggregator;
import pl.diabetes.calculator.photo.EstimationPrompt;
import pl.diabetes.calculator.photo.ModelEstimate;
import pl.diabetes.calculator.photo.PhotoEstimateResponse;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PhotoCaptureRecorderTest {

    @TempDir
    Path dir;

    private AiProperties properties(String captureDir) {
        AiProperties properties = new AiProperties();
        properties.setCaptureDir(captureDir);
        AiProperties.Model model = new AiProperties.Model();
        model.setModel("claude-x");
        model.setEffort("low");
        properties.setModels(List.of(model));
        return properties;
    }

    private static byte[] jpeg(int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpg", out);
        return out.toByteArray();
    }

    private CaptureRequest request(String requestId, byte[] photo, byte[] side, Integer refCarbs) {
        ModelEstimate estimate = new ModelEstimate("Sonnet",
                List.of(new ModelEstimate.Item("ryż, \"biały\"", 80, 28, 1, 3, 130)), ModelEstimate.Confidence.HIGH,
                "uwaga, zegarek\nwidoczny", "", 0.01, "{\"raw\":1}");
        return new CaptureRequest(Instant.parse("2026-12-13T10:00:00Z"), requestId, true, "ryż, mało",
                                  side == null ? List.of(photo) : List.of(photo, side),
                                  side == null ? List.of(photo) : List.of(photo, side), side != null, false,
                                  "Oszacuj", refCarbs, null,
                                  List.of(new CaptureRequest.Model("claude-x", 1, 1234,
                                                                   EstimateAggregator.Outcome.success(estimate)),
                                          new CaptureRequest.Model("gemini-y", 2, 50,
                                                                   EstimateAggregator.Outcome.failure(
                                                                           "G", "błąd API (HTTP 500)", null, "zepsute"))),
                                  null, PhotoEstimateResponse.rejected("msg"));
    }

    private long count(String sub) throws Exception {
        try (Stream<Path> files = Files.list(dir.resolve(sub))) {
            return files.count();
        }
    }

    @Test
    void writesImagesPromptAndCsvFilesAndStoresTheSamePhotoOnce() throws Exception {
        PhotoCaptureRecorder recorder = new PhotoCaptureRecorder(properties(dir.toString()));
        byte[] photo = jpeg(800, 800);
        byte[] side = jpeg(900, 800);

        recorder.record(request("r1", photo, side, 45));
        recorder.record(request("r2", photo, side, null));
        recorder.flush();

        assertThat(count("images/original")).isEqualTo(2);
        assertThat(count("prompts")).isEqualTo(1);
        assertThat(Files.readString(dir.resolve("prompts").resolve(
                Files.list(dir.resolve("prompts")).findFirst().orElseThrow().getFileName()))).isEqualTo(
                EstimationPrompt.SYSTEM);
        String requests = Files.readString(dir.resolve("requests.csv"), StandardCharsets.UTF_8);
        assertThat(requests.lines().count()).isEqualTo(3);
        assertThat(requests).contains("800x800", "900x800", "\"ryż, mało\"").startsWith("timestamp,request_id");
        assertThat(requests.lines().toList().get(1)).endsWith(",45,");
        String answers = Files.readString(dir.resolve("model_answers.csv"), StandardCharsets.UTF_8);
        assertThat(answers).contains("weightGrams\"\":80", "\"uwaga, zegarek\nwidoczny\"", "claude-x", ",low,ok,",
                                     ",error,błąd API (HTTP 500)", "zepsute");
    }

    @Test
    void headerAndRowsHaveTheSameNumberOfColumns() throws Exception {
        PhotoCaptureRecorder recorder = new PhotoCaptureRecorder(properties(dir.toString()));

        recorder.record(request("r1", jpeg(800, 800), null, 10));
        recorder.flush();

        assertThat(columns(Files.readAllLines(dir.resolve("requests.csv")).get(0)))
                .isEqualTo(PhotoCaptureRecorder.REQUEST_HEADER.size());
        assertThat(columns(Files.readAllLines(dir.resolve("requests.csv")).get(1)))
                .isEqualTo(PhotoCaptureRecorder.REQUEST_HEADER.size());
        String failedRow = Files.readString(dir.resolve("model_answers.csv")).split("\r\n")[2];
        assertThat(columns(failedRow)).isEqualTo(PhotoCaptureRecorder.MODEL_HEADER.size());
    }

    /** Number of fields of a CSV line, ignoring commas inside quotes. */
    private static int columns(String line) {
        int count = 1;
        boolean quoted = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                quoted = !quoted;
            } else if (c == ',' && !quoted) {
                count++;
            }
        }
        return count;
    }

    @Test
    void doesNothingWithoutADirectory() throws Exception {
        PhotoCaptureRecorder recorder = new PhotoCaptureRecorder(properties(""));

        recorder.record(request("r1", jpeg(800, 800), null, 10));
        recorder.recordConfirmed("r1", "zupa", 20, 150, null, null);
        recorder.flush();

        assertThat(recorder.enabled()).isFalse();
        assertThat(Files.list(dir).count()).isZero();
    }

    @Test
    void aWriteFailureDoesNotThrow() throws Exception {
        Path file = Files.writeString(dir.resolve("not-a-directory"), "x");
        PhotoCaptureRecorder recorder = new PhotoCaptureRecorder(properties(file.toString()));

        recorder.record(request("r1", jpeg(800, 800), null, 10));
        recorder.flush();
    }

    @Test
    void confirmedMealsAreAppendedWithTheEstimateId() throws Exception {
        PhotoCaptureRecorder recorder = new PhotoCaptureRecorder(properties(dir.toString()));

        recorder.recordConfirmed("r1", "zupa", 20, 150, null, 4);
        recorder.recordConfirmed(null, "x", 1, 1, null, null);
        recorder.flush();

        List<String> lines = Files.readAllLines(dir.resolve("confirmed.csv"));
        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).endsWith(",r1,zupa,20,150,,4");
    }
}
