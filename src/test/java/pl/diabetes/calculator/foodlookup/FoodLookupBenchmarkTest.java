package pl.diabetes.calculator.foodlookup;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import pl.diabetes.calculator.ai.EstimateAssessor;
import pl.diabetes.calculator.ai.ModelVerdict;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.photo.AgreementFlag;
import pl.diabetes.calculator.photo.AiProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Measures how well the configured models give the nutrition values of a food from its name (the AI food lookup of
 * "Dodaj posiłek"), against the foods already saved in the Nightscout food DB (read only). Calls the real AI APIs
 * (costs money), so it is skipped unless {@code FOOD_LOOKUP_BENCHMARK_NS} (the Nightscout URL) is set:
 * <pre>
 * FOOD_LOOKUP_BENCHMARK_NS=https://ns.example/ ./gradlew test --tests '*FoodLookupBenchmarkTest' -i
 * </pre>
 * Foods: those saved per 100 g or per 1 unit (as the lookup asks), a deterministic sample of
 * {@code FOOD_LOOKUP_BENCHMARK_FOODS} (default 100), half in grams and half in other units when there are enough.
 * Each food is sent {@code FOOD_LOOKUP_BENCHMARK_REPEATS} times (default 2) to every enabled model of {@code ai.models}
 * (stage 1 and stage 2 alike); enable the models with the same {@code AI_*_ENABLED} variables as in production.
 * Writes the calls to {@code FOOD_LOOKUP_BENCHMARK_OUT} (default {@code build/food-lookup-benchmark.csv}) and a markdown
 * report to {@code FOOD_LOOKUP_BENCHMARK_REPORT} (default next to it, {@code .md}).
 * {@code script/benchmark/run_food_lookup_benchmark.cmd} runs this test and puts the report into docs.
 */
@EnabledIfEnvironmentVariable(named = "FOOD_LOOKUP_BENCHMARK_NS", matches = ".+")
class FoodLookupBenchmarkTest {

    private static final double BIG_CARB_ERROR = 5;
    /** Tokens of one call, for a rough cost: the lookup prompt is about 430 tokens in and 50 out (no thinking tokens). */
    private static final int TOKENS_IN = 450;
    private static final int TOKENS_OUT = 60;

    /** One food of the Nightscout DB with the values per portion (100 g or 1 unit). */
    record Truth(String name, int portion, String unit, double carbs, double kcal) {
    }

    /** One call; {@code answer} is null when the model gave none ({@code failure} then tells why). */
    record Call(Truth food, int repeat, String model, FoodLookupAnswer answer, String failure, long millis) {

        boolean known() {
            return answer != null && answer.known();
        }
    }

    @Test
    void benchmark() throws Exception {
        AiProperties properties = loadProperties();
        List<FoodLookupModel> models = new ArrayList<>(AiFoodLookupService.createModels(properties, false));
        models.addAll(AiFoodLookupService.createModels(properties, true));
        assertThat(models).as("enabled models in ai.models with an API key").isNotEmpty();
        int foodCount = Integer.parseInt(System.getenv().getOrDefault("FOOD_LOOKUP_BENCHMARK_FOODS", "100"));
        int repeats = Integer.parseInt(System.getenv().getOrDefault("FOOD_LOOKUP_BENCHMARK_REPEATS", "2"));

        List<Truth> foods = sample(NightscoutReadClient.forBaseUrl(System.getenv("FOOD_LOOKUP_BENCHMARK_NS"))
                                                       .getFoodItems(), foodCount);
        List<String> labels = models.stream().map(FoodLookupModel::label).toList();
        System.out.printf("Benchmark: %d foods x %d repeats, models %s%n", foods.size(), repeats, labels);

        List<Call> calls = new ArrayList<>();
        for (Truth food : foods) {
            for (int repeat = 1; repeat <= repeats; repeat++) {
                int r = repeat;
                List<CompletableFuture<Call>> futures = models.stream()
                        .map(model -> CompletableFuture.supplyAsync(() -> call(model, food, r))).toList();
                List<Call> round = futures.stream().map(CompletableFuture::join).toList();
                calls.addAll(round);
                System.out.printf("%s (%d %s) true carbs=%.0f: %s%n", food.name(), food.portion(), food.unit(),
                                  food.carbs(), round.stream().map(c -> c.model() + "="
                                          + (c.known() ? c.answer().carbs() : c.failure() != null ? "ERR" : "?")).toList());
            }
        }

        Path csv = Path.of(System.getenv().getOrDefault("FOOD_LOOKUP_BENCHMARK_OUT", "build/food-lookup-benchmark.csv"));
        writeCsv(csv, calls);
        String reportEnv = System.getenv("FOOD_LOOKUP_BENCHMARK_REPORT");
        Path report = reportEnv == null || reportEnv.isBlank()
                ? Path.of(csv.toString().replaceAll("\\.csv$", "") + ".md") : Path.of(reportEnv);
        String markdown = report(properties, foods, repeats, labels, calls);
        Files.createDirectories(report.toAbsolutePath().getParent());
        Files.writeString(report, markdown, StandardCharsets.UTF_8);
        System.out.println(markdown);
    }

    private static Call call(FoodLookupModel model, Truth food, int repeat) {
        long start = System.currentTimeMillis();
        try {
            return new Call(food, repeat, model.label(), model.lookup(FoodLookupRequest.fixed(food.name(), food.unit())), null,
                            System.currentTimeMillis() - start);
        } catch (RuntimeException e) {
            return new Call(food, repeat, model.label(), null, String.valueOf(e.getMessage()),
                            System.currentTimeMillis() - start);
        }
    }

    /** Foods saved per 100 g or per 1 unit (what the lookup asks for), a deterministic mix of grams and units. */
    static List<Truth> sample(List<FoodItem> items, int count) {
        List<Truth> grams = new ArrayList<>();
        List<Truth> units = new ArrayList<>();
        for (FoodItem item : items) {
            if (item.getName() == null || item.getName().isBlank() || item.getPortion() == null || item.getUnit() == null
                || item.getCarbs() == null || item.getEnergy() == null) {
                continue;
            }
            // "name/alias": the first part is the food's own name
            String name = item.getName().split("/")[0].strip();
            boolean gram = "g".equals(item.getUnit()) && item.getPortion() == 100;
            boolean unit = !"g".equals(item.getUnit()) && item.getPortion() == 1;
            if (name.isEmpty() || !(gram || unit)) {
                continue;
            }
            (gram ? grams : units).add(new Truth(name, item.getPortion(), item.getUnit(), item.getCarbs(),
                                                 item.getEnergy()));
        }
        Collections.shuffle(grams, new Random(1));
        Collections.shuffle(units, new Random(1));
        List<Truth> sample = new ArrayList<>();
        int half = count / 2;
        sample.addAll(grams.subList(0, Math.min(grams.size(), half)));
        sample.addAll(units.subList(0, Math.min(units.size(), count - sample.size())));
        // not enough units: fill up with grams
        int next = Math.min(grams.size(), half);
        while (sample.size() < count && next < grams.size()) {
            sample.add(grams.get(next++));
        }
        return sample;
    }

    // ---- report ----

    private static String report(AiProperties properties, List<Truth> foods, int repeats, List<String> labels,
                                 List<Call> calls) {
        StringBuilder md = new StringBuilder();
        md.append("# Food lookup (text) benchmark\n\n");
        md.append("- **Foods:** ").append(foods.size()).append(" from the Nightscout food DB (")
          .append(foods.stream().filter(f -> "g".equals(f.unit())).count()).append(" per 100 g, ")
          .append(foods.stream().filter(f -> !"g".equals(f.unit())).count()).append(" per 1 unit); true values = the DB values\n");
        md.append("- **Calls per food per model:** ").append(repeats).append("; models ").append(labels).append("\n");
        md.append("- **Carb error** = |answer - DB carbs| per portion (100 g or 1 unit), in grams; bias > 0 means too many carbs.\n");
        md.append("- **Rejected** = the validator dropped the answer (unrealistic portion weight, macros heavier than the ")
          .append("portion, bad numbers). **Unknown** = the model said it does not know the food. **Failed** = API error or timeout.\n");
        md.append("- **Cost** is a rough estimate (").append(TOKENS_IN).append(" tokens in, ").append(TOKENS_OUT)
          .append(" out per call, thinking tokens not counted).\n\n");

        md.append("## Models\n\n");
        md.append("| Model | Calls | Carb error | Bias | >5 g off | kcal error | Rejected | Unknown | Failed | Time median | ~$ per call |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
        Map<String, AiProperties.Model> configs = properties.getModels().stream()
                .collect(Collectors.toMap(m -> labelOf(m), m -> m, (a, b) -> a, LinkedHashMap::new));
        for (String label : labels) {
            List<Call> mine = calls.stream().filter(c -> c.model().equals(label)).toList();
            List<Call> answered = mine.stream().filter(Call::known).toList();
            long rejected = mine.stream().filter(c -> c.failure() != null && isRejection(c.failure())).count();
            long failed = mine.stream().filter(c -> c.failure() != null && !isRejection(c.failure())).count();
            long unknown = mine.stream().filter(c -> c.answer() != null && !c.answer().known()).count();
            md.append(String.format(Locale.ROOT, "| %s | %d | %s | %s | %s | %s | %s | %s | %s | %.1f s | %s |%n", label,
                                    mine.size(), fmt(mean(answered, c -> Math.abs(err(c))), "g"),
                                    fmt(mean(answered, FoodLookupBenchmarkTest::err), "g", true),
                                    pct(answered.stream().filter(c -> Math.abs(err(c)) > BIG_CARB_ERROR).count(), answered.size()),
                                    fmt(mean(answered, c -> Math.abs(c.answer().energy() - c.food().kcal())), "kcal"),
                                    pct(rejected, mine.size()), pct(unknown, mine.size()), pct(failed, mine.size()),
                                    median(mine.stream().map(c -> c.millis() / 1000.0).toList()),
                                    cost(configs.get(label))));
        }

        md.append("\n## Carb error by the model's own confidence\n\n");
        md.append("Does the model's flag predict its error? (calls: carb error)\n\n");
        md.append("| Model | green | yellow | red |\n|---|---|---|---|\n");
        for (String label : labels) {
            StringBuilder row = new StringBuilder("| " + label + " |");
            for (AgreementFlag flag : AgreementFlag.values()) {
                List<Call> sel = calls.stream().filter(c -> c.model().equals(label) && c.known()
                                                           && c.answer().flag() == flag).toList();
                row.append(' ').append(sel.isEmpty() ? "-" : sel.size() + ": " + fmt(mean(sel, c -> Math.abs(err(c))), "g"))
                   .append(" |");
            }
            md.append(row).append('\n');
        }

        md.append("\n## Simulated lookups (the shared rules of `ai.EstimateAssessor`, from the same calls)\n\n");
        md.append("Stage 1 is asked, stage 2 only when the rules say so; the value is the mean of the answering models ")
          .append("(the outlier left out when the others outvote it). \"No outlier rule\" is the plain mean.\n\n");
        md.append("| Stage 1 | Stage 2 | Stage 2 asked | Carb error | No outlier rule | Left out | >5 g off | green / yellow / red | Nothing |\n");
        md.append("|---|---|---|---|---|---|---|---|---|\n");
        EstimateAssessor assessor = new EstimateAssessor(properties);
        for (List<List<String>> combo : combos(labels)) {
            md.append(simulate(assessor, calls, combo.get(0), combo.get(1)));
        }
        md.append("\n## Failed calls\n\n");
        calls.stream().filter(c -> c.failure() != null)
             .collect(Collectors.groupingBy(c -> c.model() + ": " + c.failure(), LinkedHashMap::new, Collectors.counting()))
             .forEach((reason, n) -> md.append("- ").append(reason).append(" (").append(n).append("x)\n"));
        return md.toString();
    }

    /** Combinations of stage 1 and stage 2 worth comparing: today's, with Haiku instead of G3.5 Lite, and others. */
    private static List<List<List<String>>> combos(List<String> labels) {
        List<List<List<String>>> combos = new ArrayList<>();
        String[][][] candidates = {
                {{"G3.6 Flash", "G3.5 Lite"}, {"Sonnet", "G3.7 Flash"}},
                {{"G3.6 Flash", "Haiku"}, {"Sonnet", "G3.7 Flash"}},
                {{"G3.6 Flash", "G3.1 Lite"}, {"Sonnet", "G3.7 Flash"}},
                {{"G3.6 Flash", "G3.7 Flash"}, {"Sonnet", "G3.5 Lite"}},
                {{"G3.6 Flash", "Sonnet"}, {"G3.7 Flash", "G3.5 Lite"}},
                {{"G3.6 Flash", "G3.5 Lite"}, {"Sonnet", "Haiku"}},
        };
        for (String[][] c : candidates) {
            List<String> stage1 = List.of(c[0]);
            List<String> stage2 = List.of(c[1]);
            if (labels.containsAll(stage1) && labels.containsAll(stage2)) {
                combos.add(List.of(stage1, stage2));
            }
        }
        return combos;
    }

    private static String simulate(EstimateAssessor assessor, List<Call> calls, List<String> stage1, List<String> stage2) {
        Map<String, List<Call>> rounds = new LinkedHashMap<>();
        for (Call c : calls) {
            rounds.computeIfAbsent(c.food().name() + "|" + c.repeat(), k -> new ArrayList<>()).add(c);
        }
        int n = 0;
        int nothing = 0;
        int escalated = 0;
        int leftOut = 0;
        int big = 0;
        double errSum = 0;
        double plainErrSum = 0;
        Map<AgreementFlag, Integer> flags = new EnumMap<>(AgreementFlag.class);
        for (List<Call> round : rounds.values()) {
            n++;
            List<ModelVerdict> first = verdicts(round, stage1);
            EstimateAssessor.StageOneDecision decision = assessor.afterStageOne(first, true);
            if (decision.next() == EstimateAssessor.Next.STOP) {
                nothing++;
                continue;
            }
            List<ModelVerdict> all = new ArrayList<>(first);
            boolean second = decision.next() == EstimateAssessor.Next.ESCALATE;
            if (second) {
                escalated++;
                all.addAll(verdicts(round, stage2));
            }
            EstimateAssessor.Assessment assessment = assessor.assess(all, second);
            double truth = round.get(0).food().carbs();
            List<ModelVerdict> answers = all.stream().filter(ModelVerdict::answered).toList();
            double plain = answers.stream().mapToDouble(ModelVerdict::carbs).average().orElse(0);
            double kept = answers.stream().filter(a -> !a.label().equals(assessment.excluded()))
                                 .mapToDouble(ModelVerdict::carbs).average().orElse(0);
            if (assessment.excluded() != null) {
                leftOut++;
            }
            errSum += Math.abs(kept - truth);
            plainErrSum += Math.abs(plain - truth);
            if (Math.abs(kept - truth) > BIG_CARB_ERROR) {
                big++;
            }
            flags.merge(assessment.flag(), 1, Integer::sum);
        }
        int answered = n - nothing;
        return String.format(Locale.ROOT, "| %s | %s | %s | %.1f g | %.1f g | %s | %s | %d / %d / %d | %s |%n",
                             String.join(" + ", stage1), String.join(" + ", stage2), pct(escalated, n),
                             answered == 0 ? 0 : errSum / answered, answered == 0 ? 0 : plainErrSum / answered,
                             pct(leftOut, answered), pct(big, answered), flags.getOrDefault(AgreementFlag.GREEN, 0),
                             flags.getOrDefault(AgreementFlag.YELLOW, 0), flags.getOrDefault(AgreementFlag.RED, 0),
                             pct(nothing, n));
    }

    private static List<ModelVerdict> verdicts(List<Call> round, List<String> labels) {
        List<ModelVerdict> verdicts = new ArrayList<>();
        for (String label : labels) {
            Call call = round.stream().filter(c -> c.model().equals(label)).findFirst().orElseThrow();
            verdicts.add(call.known()
                         ? ModelVerdict.answer(label, call.answer().carbs(), call.answer().energy(), call.answer().flag())
                         : ModelVerdict.silent(label));
        }
        return verdicts;
    }

    // ---- helpers ----

    private static double err(Call c) {
        return c.answer().carbs() - c.food().carbs();
    }

    private static boolean isRejection(String failure) {
        return failure.contains("nierealn") || failure.contains("makroskładniki") || failure.contains("niepoprawn");
    }

    private static String labelOf(AiProperties.Model model) {
        return model.getLabel() == null || model.getLabel().isBlank() ? model.getModel() : model.getLabel();
    }

    private static String cost(AiProperties.Model model) {
        if (model == null) {
            return "-";
        }
        double usd = (TOKENS_IN * model.getInputUsdPerMtok() + TOKENS_OUT * model.getOutputUsdPerMtok()) / 1_000_000;
        return String.format(Locale.ROOT, "$%.5f", usd);
    }

    private static double mean(List<Call> calls, java.util.function.ToDoubleFunction<Call> value) {
        return calls.isEmpty() ? Double.NaN : calls.stream().mapToDouble(value).average().orElse(Double.NaN);
    }

    private static double median(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        return sorted.isEmpty() ? 0 : sorted.get(sorted.size() / 2);
    }

    private static String fmt(double value, String unit) {
        return fmt(value, unit, false);
    }

    private static String fmt(double value, String unit, boolean signed) {
        return Double.isNaN(value) ? "-" : String.format(Locale.ROOT, signed ? "%+.1f %s" : "%.1f %s", value, unit);
    }

    private static String pct(long part, long whole) {
        return whole == 0 ? "-" : String.format(Locale.ROOT, "%d%%", Math.round(part * 100.0 / whole));
    }

    private static void writeCsv(Path path, List<Call> calls) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        List<String> lines = new ArrayList<>();
        lines.add("food,unit,portion,true_carbs,true_kcal,repeat,model,known,carbs,kcal,portion_grams,flag,failure,millis");
        for (Call c : calls) {
            FoodLookupAnswer a = c.answer();
            lines.add(String.join(",", quote(c.food().name()), c.food().unit(), String.valueOf(c.food().portion()),
                                  String.valueOf(c.food().carbs()), String.valueOf(c.food().kcal()),
                                  String.valueOf(c.repeat()), quote(c.model()), String.valueOf(a != null && a.known()),
                                  a != null && a.known() ? String.valueOf(a.carbs()) : "",
                                  a != null && a.known() ? String.valueOf(a.energy()) : "",
                                  a != null && a.known() ? String.valueOf(a.portionGrams()) : "",
                                  a != null && a.known() ? String.valueOf(a.flag()) : "",
                                  quote(c.failure() == null ? "" : c.failure()), String.valueOf(c.millis())));
        }
        Files.write(path, lines, StandardCharsets.UTF_8);
    }

    private static String quote(String value) {
        return '"' + value.replace("\"", "\"\"") + '"';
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
}
