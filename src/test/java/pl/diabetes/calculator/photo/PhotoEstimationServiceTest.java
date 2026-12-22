package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PhotoEstimationServiceTest {

    static byte[] jpeg(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpeg", out);
        return out.toByteArray();
    }

    private static FoodPhotoEstimator fixed(String label, int carbs, int energy) {
        return new FoodPhotoEstimator() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                return EstimateAggregatorTest.estimate(label, carbs, energy);
            }
        };
    }

    /** Like {@link #fixed} but a second-stage model; counts its calls. */
    private static FoodPhotoEstimator escalation(String label, int carbs, int energy, AtomicInteger calls) {
        return new FoodPhotoEstimator() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public boolean escalation() {
                return true;
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                calls.incrementAndGet();
                return EstimateAggregatorTest.estimate(label, carbs, energy);
            }
        };
    }

    private static FoodPhotoEstimator failing(String label, RuntimeException exception) {
        return new FoodPhotoEstimator() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                throw exception;
            }
        };
    }

    private static FoodPhotoEstimator hanging(String label) {
        return new FoodPhotoEstimator() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("should have timed out");
            }
        };
    }

    /** Answers only after {@code release} is counted down; its API model id is {@code model}. */
    private static FoodPhotoEstimator blocked(String label, String model, CountDownLatch release) {
        return new FoodPhotoEstimator() {
            @Override
            public String label() {
                return label;
            }

            @Override
            public String model() {
                return model;
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return EstimateAggregatorTest.estimate(label, 40, 300);
            }
        };
    }

    /** Records the request it got and asks a question. */
    private static FoodPhotoEstimator recording(List<PhotoRequest> requests) {
        return new FoodPhotoEstimator() {
            @Override
            public String label() {
                return "Rec";
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                throw new IllegalStateException("the full request must be used");
            }

            @Override
            public ModelEstimate estimate(PhotoRequest request) {
                requests.add(request);
                return EstimateAggregatorTest.estimate("Rec", 40, 300).withQuestion("Czy sos jest słodki?");
            }
        };
    }

    private static PhotoEstimationService service(FoodPhotoEstimator... estimators) {
        AiProperties properties = new AiProperties();
        properties.setTimeoutSeconds(1);
        return new PhotoEstimationService(List.of(estimators), properties);
    }

    @Test
    void combinesModelsAndReportsFailures() throws Exception {
        PhotoEstimateResponse response = service(fixed("Claude", 40, 300),
                                                 fixed("Gemini", 42, 310),
                                                 failing("Trzeci", new EstimationException("błąd API (HTTP 500)")),
                                                 failing("Czwarty", new IllegalStateException("bug")))
                .estimate(jpeg(1000, 800), "ryż");

        assertThat(response.flag()).isEqualTo(AgreementFlag.GREEN);
        assertThat(response.carbs()).isEqualTo(41);
        assertThat(response.message()).contains("❌ Trzeci: błąd API (HTTP 500)").contains("❌ Czwarty: nieoczekiwany błąd");
    }

    @Test
    void reportsProgressWhileModelsWork() throws Exception {
        AiProperties properties = new AiProperties();
        properties.setTimeoutSeconds(30);
        CountDownLatch release = new CountDownLatch(1);
        PhotoEstimationService service = new PhotoEstimationService(
                List.of(fixed("Gemini", 42, 310), blocked("Opus", "claude-opus-5-5", release)), properties);
        assertThat(service.progress("req-1")).isEmpty();

        CompletableFuture<PhotoEstimateResponse> response =
                CompletableFuture.supplyAsync(() -> service.estimate(jpegUnchecked(1000, 800), null, "req-1"));
        EstimateProgress waiting = null;
        for (int i = 0; i < 100 && (waiting == null || waiting.answered() < 1); i++) {
            Thread.sleep(20);
            waiting = service.progress("req-1").orElse(null);
        }
        assertThat(waiting).isEqualTo(new EstimateProgress(2, 1, List.of("claude-opus-5-5"), false));

        release.countDown();
        assertThat(response.get(10, TimeUnit.SECONDS).carbs()).isEqualTo(41);
        assertThat(service.progress("req-1")).contains(new EstimateProgress(2, 2, List.of(), true));
    }

    @Test
    void agreeingFirstStageDoesNotAskTheEscalationModels() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PhotoEstimateResponse response = service(fixed("G3.6", 40, 300), fixed("Lite", 43, 310),
                                                 escalation("Sonnet", 80, 600, calls))
                .estimate(jpeg(1000, 800), null, "req-3");

        assertThat(calls.get()).isZero();
        assertThat(response.carbs()).isEqualTo(42); // 41.5
        assertThat(response.message()).doesNotContain("Sonnet").doesNotContain("🔁");
    }

    @Test
    void lowConfidenceInTheFirstStageAsksTheEscalationModels() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FoodPhotoEstimator unsure = new FoodPhotoEstimator() {
            @Override
            public String label() {
                return "Lite";
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                return EstimateAggregatorTest.estimate("Lite", 41, 305, ModelEstimate.Confidence.LOW, "");
            }
        };
        PhotoEstimateResponse response = service(fixed("G3.6", 40, 300), unsure,
                                                 escalation("Sonnet", 42, 310, calls),
                                                 escalation("G3.7", 43, 315, calls))
                .estimate(jpeg(1000, 800), null);

        assertThat(calls.get()).isEqualTo(2);
        assertThat(response.message()).contains("🔁 Niska pewność: Lite – dopytano: Sonnet, G3.7");
    }

    @Test
    void disagreeingFirstStageAsksTheEscalationModelsAndAveragesAll() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PhotoEstimationService service = service(fixed("G3.6", 40, 300), fixed("Lite", 60, 400),
                                                 escalation("Sonnet", 50, 350, calls),
                                                 escalation("G3.7", 54, 370, calls));

        PhotoEstimateResponse response = service.estimate(jpeg(1000, 800), null, "req-4");

        assertThat(calls.get()).isEqualTo(2);
        assertThat(response.carbs()).isEqualTo(55); // 40 is furthest from the median (52) and left out: (60 + 50 + 54) / 3
        assertThat(response.message()).contains("🔁 Modele podstawowe różniły się – dopytano: Sonnet, G3.7");
        assertThat(service.progress("req-4")).contains(new EstimateProgress(4, 4, List.of(), true));
    }

    @Test
    void failedFirstStageModelAsksTheEscalationModels() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PhotoEstimateResponse response = service(fixed("G3.6", 40, 300),
                                                 failing("Lite", new EstimationException("błąd API (HTTP 500)")),
                                                 escalation("Sonnet", 44, 320, calls))
                .estimate(jpeg(1000, 800), null);

        assertThat(calls.get()).isEqualTo(1);
        assertThat(response.carbs()).isEqualTo(42);
    }

    @Test
    void onlyEscalationModelsAreAskedAtOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PhotoEstimateResponse response = service(escalation("Sonnet", 40, 300, calls), escalation("G3.7", 42, 310, calls))
                .estimate(jpeg(1000, 800), null);

        assertThat(calls.get()).isEqualTo(2);
        assertThat(response.carbs()).isEqualTo(41);
        assertThat(response.message()).doesNotContain("🔁");
    }

    @Test
    void timedOutModelCountsAsAnswered() throws Exception {
        PhotoEstimationService service = service(fixed("Claude", 40, 300), hanging("Gemini"));

        service.estimate(jpeg(1000, 800), null, "req-2");

        assertThat(service.progress("req-2")).contains(new EstimateProgress(2, 2, List.of(), true));
    }

    @Test
    void slowModelTimesOut() throws Exception {
        long start = System.currentTimeMillis();

        PhotoEstimateResponse response = service(fixed("Claude", 40, 300), hanging("Gemini")).estimate(jpeg(1000, 800), null);

        assertThat(System.currentTimeMillis() - start).isLessThan(10_000);
        assertThat(response.message()).contains("❌ Gemini: brak odpowiedzi (przekroczono czas)");
        assertThat(response.carbs()).isEqualTo(40);
        assertThat(response.requiresExtraConfirmation()).isTrue();
    }

    @Test
    void serverErrorModelIsLeftOutOfTheMean() throws Exception {
        PhotoEstimateResponse response = service(fixed("A", 40, 300),
                                                 failing("B", new EstimationException("błąd API (HTTP 503)")),
                                                 fixed("C", 44, 320))
                .estimate(jpeg(1000, 800), null);

        assertThat(response.carbs()).isEqualTo(42);
        assertThat(response.energy()).isEqualTo(310);
        assertThat(response.message()).contains("❌ B: błąd API (HTTP 503)");
    }

    @Test
    void rejectsLowResolutionPhotoWithoutAskingModels() throws Exception {
        PhotoEstimateResponse response = service(failing("Claude", new IllegalStateException("must not be called")))
                .estimate(jpeg(1000, 700), null);

        assertThat(response.confirmable()).isFalse();
        assertThat(response.message()).isEqualTo("❌ Zdjęcie ma za niską rozdzielczość (1000×700, min. 768 px krótszego boku).");
    }

    @Test
    void sendsTheSidePhotoAndReturnsQuestions() throws Exception {
        List<PhotoRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();

        PhotoEstimateResponse response = service(recording(requests))
                .estimate(jpeg(1000, 800), jpeg(900, 800), "zupa", null, true);

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).hasSidePhoto()).isTrue();
        assertThat(requests.get(0).note()).isEqualTo("zupa");
        assertThat(requests.get(0).questionsAllowed()).isTrue();
        assertThat(response.questions()).containsExactly("Czy sos jest słodki?");
    }

    @Test
    void sendsTheLabelPhotoLastAndKeepsTheNote() throws Exception {
        List<PhotoRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();

        service(recording(requests)).estimate(jpeg(1000, 800), jpeg(900, 800), jpeg(800, 1000), "kanapka", null, true);
        service(recording(requests)).estimate(jpeg(1000, 800), null, jpeg(800, 1000), "jogurt", null, true);
        service(recording(requests)).estimate(jpeg(1000, 800), null, null, "zupa", null, true);

        assertThat(requests).hasSize(3);
        assertThat(requests.get(0).images()).hasSize(3);
        assertThat(requests.get(0).hasSidePhoto()).isTrue();
        assertThat(requests.get(0).hasLabelPhoto()).isTrue();
        assertThat(requests.get(0).note()).isEqualTo("kanapka");
        assertThat(requests.get(1).images()).hasSize(2);
        assertThat(requests.get(1).hasSidePhoto()).isFalse(); // the second image is the label, not the side view
        assertThat(requests.get(1).hasLabelPhoto()).isTrue();
        assertThat(requests.get(1).note()).isEqualTo("jogurt");
        assertThat(requests.get(2).hasLabelPhoto()).isFalse();
    }

    @Test
    void rejectsBadLabelPhoto() throws Exception {
        PhotoEstimateResponse response = service(fixed("Claude", 1, 1))
                .estimate(jpeg(1000, 800), null, "hello".getBytes(), null, null, true);

        assertThat(response.confirmable()).isFalse();
        assertThat(response.message()).startsWith("❌ Zdjęcie etykiety: ");
    }

    @Test
    void returnsNoQuestionsWhenTheUserAlreadyAnswered() throws Exception {
        List<PhotoRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();

        PhotoEstimateResponse response = service(recording(requests)).estimate(jpeg(1000, 800), null, "x", null, false);

        assertThat(requests.get(0).hasSidePhoto()).isFalse();
        assertThat(requests.get(0).questionsAllowed()).isFalse();
        assertThat(response.questions()).isEmpty();
    }

    @Test
    void rejectsBadSidePhoto() throws Exception {
        PhotoEstimateResponse response = service(fixed("Claude", 1, 1))
                .estimate(jpeg(1000, 800), "hello".getBytes(), null, null, true);

        assertThat(response.confirmable()).isFalse();
        assertThat(response.message()).startsWith("❌ Zdjęcie z boku: ");
    }

    @Test
    void rejectsNonImage() {
        PhotoEstimateResponse response = service(fixed("Claude", 1, 1)).estimate("hello".getBytes(), null);

        assertThat(response.message()).isEqualTo("❌ Nie udało się odczytać zdjęcia (obsługiwane: JPEG, PNG).");
    }

    @Test
    void scalesLargePhotosDown() throws Exception {
        byte[] prepared = new ImagePreparer(768, 1568).prepare(jpeg(4000, 3000));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(prepared));
        assertThat(image.getWidth()).isEqualTo(1568);
        assertThat(image.getHeight()).isEqualTo(1176);
    }

    @Test
    void keepsSizeOfPhotosWithinLimits() throws Exception {
        byte[] prepared = new ImagePreparer(768, 1568).prepare(jpeg(1024, 768));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(prepared));
        assertThat(image.getWidth()).isEqualTo(1024);
        assertThat(image.getHeight()).isEqualTo(768);
    }

    private static byte[] jpegUnchecked(int width, int height) {
        try {
            return jpeg(width, height);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void progressEndpoint() throws Exception {
        PhotoEstimationService service = service(fixed("Claude", 40, 300), fixed("Gemini", 42, 310));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PhotoEstimateController(service)).build();

        mvc.perform(get("/meal/photo/estimate/progress").param("requestId", "abc-1"))
           .andExpect(status().isNotFound());

        mvc.perform(multipart("/meal/photo/estimate").file(new MockMultipartFile("photo", "photo.jpg", "image/jpeg",
                                                                                 jpeg(1000, 800)))
                                                     .param("requestId", "abc-1"))
           .andExpect(status().isOk());
        mvc.perform(get("/meal/photo/estimate/progress").param("requestId", "abc-1"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.total").value(2))
           .andExpect(jsonPath("$.answered").value(2))
           .andExpect(jsonPath("$.waitingFor").isEmpty())
           .andExpect(jsonPath("$.done").value(true));
    }

    @Test
    void endpointReturnsJson() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PhotoEstimateController(
                service(fixed("Claude", 40, 300), fixed("Gemini", 80, 600)))).build();

        mvc.perform(multipart("/meal/photo/estimate").file(new MockMultipartFile("photo", "photo.jpg", "image/jpeg",
                                                                                 jpeg(1000, 800)))
                                                     .file(new MockMultipartFile("sidePhoto", "side.jpg", "image/jpeg",
                                                                                 jpeg(1000, 800)))
                                                     .param("note", "pizza")
                                                     .param("questionsAllowed", "false"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.questions").isEmpty())
           .andExpect(jsonPath("$.flag").value("RED"))
           .andExpect(jsonPath("$.confirmable").value(true))
           .andExpect(jsonPath("$.requiresExtraConfirmation").value(true))
           .andExpect(jsonPath("$.carbs").value(60))
           .andExpect(jsonPath("$.energy").value(450))
           .andExpect(jsonPath("$.mealName").value("chleb"))
           .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void referenceValuesAreSavedForTheBenchmarkButNeverSentToTheModels() throws Exception {
        List<String> notesSeen = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<String> userTexts = new java.util.concurrent.CopyOnWriteArrayList<>();
        FoodPhotoEstimator spy = new FoodPhotoEstimator() {
            @Override
            public String label() {
                return "Spy";
            }

            @Override
            public ModelEstimate estimate(byte[] image, String note) {
                return estimate(new PhotoRequest(List.of(image), note, true));
            }

            @Override
            public ModelEstimate estimate(PhotoRequest request) {
                notesSeen.add(String.valueOf(request.note()));
                userTexts.add(EstimationPrompt.userText(request.note(), request.hasSidePhoto(), request.hasLabelPhoto(),
                                                        request.questionsAllowed()));
                return EstimateAggregatorTest.estimate("Spy", 30, 200);
            }
        };
        AiProperties properties = new AiProperties();
        org.mockito.ArgumentCaptor<pl.diabetes.calculator.photo.capture.CaptureRequest> captured =
                org.mockito.ArgumentCaptor.forClass(pl.diabetes.calculator.photo.capture.CaptureRequest.class);
        pl.diabetes.calculator.photo.capture.PhotoCaptureRecorder recorder =
                org.mockito.Mockito.mock(pl.diabetes.calculator.photo.capture.PhotoCaptureRecorder.class);
        PhotoEstimationService service = new PhotoEstimationService(List.of(spy), properties, recorder);

        service.estimate(jpeg(800, 800), jpeg(800, 900), null, "mała kanapka", "req-1", true, 4567, 8910);

        assertThat(notesSeen).containsExactly("mała kanapka");
        assertThat(userTexts).noneMatch(text -> text.contains("4567") || text.contains("8910"));
        org.mockito.Mockito.verify(recorder).record(captured.capture());
        pl.diabetes.calculator.photo.capture.CaptureRequest saved = captured.getValue();
        assertThat(saved.refCarbs()).isEqualTo(4567);
        assertThat(saved.refKcal()).isEqualTo(8910);
        assertThat(saved.requestId()).isEqualTo("req-1");
        assertThat(saved.originals()).hasSize(2);
        assertThat(saved.sent()).hasSize(2);
        assertThat(saved.hasSide()).isTrue();
        assertThat(saved.models()).hasSize(1);
        assertThat(saved.models().get(0).stage()).isEqualTo(1);
        assertThat(saved.models().get(0).outcome().estimate()).isNotNull();
    }
}
