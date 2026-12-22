package pl.diabetes.calculator.helpers;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import pl.diabetes.calculator.cache.FoodCache;
import pl.diabetes.calculator.cache.TestFoodCaches;
import pl.diabetes.calculator.model.FoodQueryBuilder;
import pl.diabetes.calculator.model.FoodQueryExecutor;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.repository.UnexpectedQueryRepository;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the real queries that were not found or gave a list of options before 21.12.2026 (table
 * {@code unexpected_query}) on the food DB of that day, and writes what each finds to
 * {@code build/food-search-benchmark.tsv}, to compare after a change of the search (docs/benchmark-reports/
 * 2026-12-21_food-search.md). Free and offline: no AI.
 */
class FoodSearchBenchmarkTest {

    @Test
    void realQueries() throws Exception {
        List<String> queries;
        try (InputStream in = getClass().getResourceAsStream("/unexpected_queries_2026-12-21.json")) {
            queries = new ObjectMapper().readValue(in, new TypeReference<>() {
            });
        }
        FoodCache cache = TestFoodCaches.production();
        FoodSearchService search = new FoodSearchService(cache, Mockito.mock(pl.diabetes.calculator.repository.MealHistoryRepository.class));
        FoodQueryExecutor executor = new FoodQueryExecutor(search, new FoodQueryBuilder(),
                                                           Mockito.mock(UnexpectedQueryRepository.class));
        List<String> lines = new ArrayList<>();
        for (String query : queries) {
            String q = query.replace(",", "");
            StringBuilder line = new StringBuilder(query).append("\t");
            try {
                for (FoodQueryResult r : executor.executeQuery(q)) {
                    line.append(r.getType())
                        .append(" ")
                        .append(r.getCount())
                        .append(" ")
                        .append(r.getItems()
                                 .stream()
                                 .map(i -> i.getName() + "|" + i.getUnit())
                                 .toList())
                        .append("; ");
                }
            } catch (Exception e) {
                line.append("EXC ")
                    .append(e.getMessage());
            }
            lines.add(line.toString());
        }
        Files.createDirectories(Path.of("build"));
        Files.write(Path.of("build/food-search-benchmark.tsv"), lines, StandardCharsets.UTF_8);
        // every query gives a food or nothing, never an error
        org.assertj.core.api.Assertions.assertThat(lines)
                                       .noneMatch(line -> line.contains("\tEXC "));
    }
}
