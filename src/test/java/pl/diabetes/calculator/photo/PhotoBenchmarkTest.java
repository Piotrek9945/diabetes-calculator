package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Measures how well the configured models estimate carbs and kcal on photos with known values. Calls the real AI APIs
 * (costs money), so it is skipped unless {@code PHOTO_BENCHMARK_DIR} is set:
 * <pre>
 * PHOTO_BENCHMARK_DIR=script/benchmark/test_meals_data_input ./gradlew test --tests '*PhotoBenchmarkTest' -i
 * </pre>
 * The directory holds the photos and {@code labels.csv} (columns {@code file,carbs_g,kcal}, other columns are ignored,
 * plus the optional last column {@code user_input}: the user's description of the meal, sent with the photo like the
 * app's note; empty = no description; quote it if it contains a comma) and the optional column {@code side_file}: a
 * second photo of the same meal from the side, sent after the first one as the app does; empty = top photo only). The first {@code PHOTO_BENCHMARK_MEALS} rows of
 * labels.csv are used (default 40). Models come from {@code ai.models} in {@code application.yml}; only enabled ones run, so the same
 * {@code AI_*_ENABLED} variables as in production select them. Each photo is sent {@code PHOTO_BENCHMARK_REPEATS}
 * times (default 3). Every enabled model is called each time; besides each model, the answer production would give
 * ("AVG": the first-stage mean, or the mean of all when the first stage disagrees) is scored too.
 * Results per call go to {@code PHOTO_BENCHMARK_OUT} (default {@code results.csv} in the photo directory); the summary
 * is printed. {@code script/benchmark/run_photo_benchmark.cmd} runs this test and writes a dated markdown report.
 */
@EnabledIfEnvironmentVariable(named = "PHOTO_BENCHMARK_DIR", matches = ".+")
class PhotoBenchmarkTest {

    private static final String AVERAGE = "AVG";
    /** An error above this many grams of carbs is about 1 unit of insulin or more for most people. */
    private static final int BIG_CARB_ERROR = 10;

    private static final int DEFAULT_MEALS = 40;

    /** {@code sideFile} is the optional photo from the side, "" = none. */
    record Label(String file, double carbs, double kcal, String note, String sideFile) {

        Label(String file, double carbs, double kcal, String note) {
            this(file, carbs, kcal, note, "");
        }
    }

    /** One answer; {@code estimate} is null when the model failed. */
    record Result(String file, int repeat, String model, ModelEstimate estimate, Integer carbs, Integer kcal,
                  String error, long millis) {

        static Result success(Label label, int repeat, String model, ModelEstimate estimate, long millis) {
            return new Result(label.file(), repeat, model, estimate, estimate.carbs(), estimate.energy(), null, millis);
        }

        static Result failure(Label label, int repeat, String model, String error, long millis) {
            return new Result(label.file(), repeat, model, null, null, null, error, millis);
        }
    }

    @Test
    void benchmark() throws Exception {
        Path dir = Path.of(System.getenv("PHOTO_BENCHMARK_DIR"));
        int repeats = Integer.parseInt(System.getenv().getOrDefault("PHOTO_BENCHMARK_REPEATS", "3"));
        AiProperties properties = loadProperties();
        List<FoodPhotoEstimator> estimators = PhotoEstimationService.createEstimators(properties);
        assertThat(estimators).as("enabled models in ai.models").isNotEmpty();
        // No minimum resolution: dataset photos may be smaller than what the app accepts (Nutrition5k: 640x480),
        // and the benchmark measures the estimate, not the input check.
        ImagePreparer preparer = new ImagePreparer(0, properties.getMaxImageLongSide());
        EstimateAggregator aggregator = new EstimateAggregator(properties);
        int meals = Integer.parseInt(System.getenv().getOrDefault("PHOTO_BENCHMARK_MEALS", String.valueOf(DEFAULT_MEALS)));
        List<Label> all = readLabels(dir, Integer.MAX_VALUE);
        List<Label> labels = readLabels(dir, meals);
        System.out.printf("Benchmark: %d of %d meals x %d repeats, models %s%n", labels.size(), all.size(), repeats,
                          estimators.stream().map(FoodPhotoEstimator::label).toList());

        List<Result> results = new ArrayList<>();
        int escalatedRounds = 0;
        for (Label label : labels) {
            List<byte[]> images = new ArrayList<>();
            images.add(preparer.prepare(Files.readAllBytes(dir.resolve(label.file()))));
            if (!label.sideFile().isEmpty()) {
                images.add(preparer.prepare(Files.readAllBytes(dir.resolve(label.sideFile()))));
            }
            // the first round of the app: questions allowed, no label photo
            PhotoRequest request = new PhotoRequest(images, label.note(), true);
            for (int repeat = 1; repeat <= repeats; repeat++) {
                int r = repeat;
                List<CompletableFuture<Result>> futures = estimators.stream()
                        .map(estimator -> CompletableFuture.supplyAsync(() -> call(estimator, request, label, r)))
                        .toList();
                List<EstimateAggregator.Outcome> outcomes = new ArrayList<>();
                List<EstimateAggregator.Outcome> firstStage = new ArrayList<>();
                for (int i = 0; i < estimators.size(); i++) {
                    Result result = futures.get(i).join();
                    results.add(result);
                    EstimateAggregator.Outcome outcome = result.error() == null
                                                         ? EstimateAggregator.Outcome.success(result.estimate())
                                                         : EstimateAggregator.Outcome.failure(result.model(), result.error());
                    outcomes.add(outcome);
                    if (!estimators.get(i).escalation()) {
                        firstStage.add(outcome);
                    }
                }
                // AVG = what production answers: every model is called here, but the escalation models count only
                // when the first stage disagrees (as in PhotoEstimationService)
                boolean twoStages = !firstStage.isEmpty() && firstStage.size() < outcomes.size();
                boolean escalate = twoStages && aggregator.needsEscalation(firstStage);
                if (escalate) {
                    escalatedRounds++;
                }
                PhotoEstimateResponse response = aggregator.aggregate(twoStages && !escalate ? firstStage : outcomes);
                results.add(response.carbs() == null
                                    ? Result.failure(label, repeat, AVERAGE, "rejected", 0)
                                    : new Result(label.file(), repeat, AVERAGE, null, response.carbs(),
                                                 response.energy(), null, 0));
                System.out.printf("%s #%d true carbs=%.0f: %s%n", label.file(), repeat, label.carbs(),
                                  results.subList(results.size() - estimators.size() - 1, results.size()).stream()
                                         .map(x -> x.model() + "=" + (x.carbs() == null ? "ERR" : x.carbs()))
                                         .toList());
            }
        }
        String out = System.getenv("PHOTO_BENCHMARK_OUT");
        writeResults(out == null || out.isBlank() ? dir.resolve("results.csv") : Path.of(out), results);
        printSummary(labels, results);
        System.out.printf("AVG used the escalation models in %d of %d rounds%n", escalatedRounds,
                          labels.size() * repeats);
    }

    private static Result call(FoodPhotoEstimator estimator, PhotoRequest request, Label label, int repeat) {
        long start = System.currentTimeMillis();
        try {
            ModelEstimate estimate = estimator.estimate(request);
            return Result.success(label, repeat, estimator.label(), estimate, System.currentTimeMillis() - start);
        } catch (EstimationException e) {
            return Result.failure(label, repeat, estimator.label(), e.getMessage(), System.currentTimeMillis() - start);
        } catch (RuntimeException e) {
            return Result.failure(label, repeat, estimator.label(), e.toString(), System.currentTimeMillis() - start);
        }
    }

    /** Binds {@code ai.*} from application.yml the way Spring Boot does, resolving the environment placeholders. */
    static AiProperties loadProperties() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        for (PropertySource<?> source : new YamlPropertySourceLoader().load("application.yml",
                                                                           new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        return Binder.get(environment).bind("ai", AiProperties.class).orElseGet(AiProperties::new);
    }

    /**
     * The first {@code limit} meals of {@code dir/labels.csv}. The user input is the optional {@code user_input}
     * column: no such column, a missing or an empty cell = no description. The same for the side photo
     * ({@code side_file}).
     *
     * @throws IllegalStateException when a required column or the photo of a returned meal is missing
     */
    static List<Label> readLabels(Path dir, int limit) throws IOException {
        List<String> lines = Files.readAllLines(dir.resolve("labels.csv"), StandardCharsets.UTF_8);
        List<String> header = csvCells(lines.get(0)).stream().map(String::trim).toList();
        int file = header.indexOf("file");
        int carbs = header.indexOf("carbs_g");
        int kcal = header.indexOf("kcal");
        int userInput = header.indexOf("user_input");
        int side = header.indexOf("side_file");
        if (file < 0 || carbs < 0 || kcal < 0) {
            throw new IllegalStateException("labels.csv needs the columns file, carbs_g, kcal: " + header);
        }
        List<Label> labels = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            if (labels.size() >= limit) {
                break;
            }
            if (line.isBlank()) {
                continue;
            }
            List<String> cells = csvCells(line);
            String name = cells.get(file).trim();
            String sideName = side >= 0 && side < cells.size() ? cells.get(side).trim() : "";
            for (String photo : List.of(name, sideName)) {
                if (limit != Integer.MAX_VALUE && !photo.isEmpty() && !Files.exists(dir.resolve(photo))) {
                    throw new IllegalStateException("Missing photo " + dir.resolve(photo));
                }
            }
            String note = userInput >= 0 && userInput < cells.size() ? cells.get(userInput).strip() : "";
            labels.add(new Label(name, Double.parseDouble(cells.get(carbs).trim()),
                                 Double.parseDouble(cells.get(kcal).trim()), note, sideName));
        }
        return labels;
    }

    /** The cells of one CSV line; a cell in double quotes may contain commas, {@code ""} inside it is a quote. */
    static List<String> csvCells(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    private static void writeResults(Path csv, List<Result> results) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("file,repeat,model,carbs_g,kcal,millis,error,confidence");
        for (Result r : results) {
            lines.add(String.join(",", r.file(), String.valueOf(r.repeat()), r.model(),
                                  r.carbs() == null ? "" : r.carbs().toString(),
                                  r.kcal() == null ? "" : r.kcal().toString(), String.valueOf(r.millis()),
                                  r.error() == null ? "" : '"' + r.error().replace("\"", "'") + '"',
                                  r.estimate() == null || r.estimate().confidence() == null
                                          ? "" : r.estimate().confidence().name().toLowerCase(Locale.ROOT)));
        }
        Files.write(csv, lines, StandardCharsets.UTF_8);
        System.out.println("Per-call results: " + csv);
    }

    static void printSummary(List<Label> labels, List<Result> results) {
        Map<String, Label> byFile = new LinkedHashMap<>();
        labels.forEach(label -> byFile.put(label.file(), label));
        Map<String, List<Result>> byModel = new LinkedHashMap<>();
        results.forEach(r -> byModel.computeIfAbsent(r.model(), k -> new ArrayList<>()).add(r));

        System.out.println();
        System.out.println("model    calls  failed  carbMAE(g)  carbMAE(%)  carbBias(g)  >10g off  kcalMAE  avg s");
        byModel.forEach((model, list) -> {
            List<Result> ok = list.stream().filter(r -> r.carbs() != null).toList();
            double carbAbs = 0, carbPct = 0, carbBias = 0, kcalAbs = 0;
            int bigErrors = 0;
            for (Result r : ok) {
                Label truth = byFile.get(r.file());
                double diff = r.carbs() - truth.carbs();
                carbAbs += Math.abs(diff);
                carbPct += Math.abs(diff) / truth.carbs() * 100;
                carbBias += diff;
                kcalAbs += Math.abs(r.kcal() - truth.kcal());
                if (Math.abs(diff) > BIG_CARB_ERROR) {
                    bigErrors++;
                }
            }
            int n = Math.max(ok.size(), 1);
            double seconds = list.stream().mapToLong(Result::millis).average().orElse(0) / 1000;
            System.out.printf(Locale.ROOT, "%-8s %5d  %6d  %10.1f  %9.1f%%  %+11.1f  %7.0f%%  %7.0f  %5.1f%n", model,
                              list.size(), list.size() - ok.size(), carbAbs / n, carbPct / n, carbBias / n,
                              100.0 * bigErrors / n, kcalAbs / n, seconds);
        });
    }
}
