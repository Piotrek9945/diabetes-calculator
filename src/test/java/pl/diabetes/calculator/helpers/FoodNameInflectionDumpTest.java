package pl.diabetes.calculator.helpers;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.cache.TestFoodCaches;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Writes the genitive of every main food name of the production fixture to {@code build/food-name-genitive.tsv}. */
class FoodNameInflectionDumpTest {

    @Test
    void dump() throws Exception {
        TreeSet<String> names = new TreeSet<>();
        for (FoodItem item : TestFoodCaches.production()
                                           .getFoodItems()) {
            names.add(item.getName());
        }
        List<String> rows = new ArrayList<>();
        int changed = 0;
        long start = System.nanoTime();
        for (String name : names) {
            String genitive = FoodNameInflection.genitive(name);
            if (!genitive.equals(name)) {
                changed++;
            }
            rows.add((genitive.equals(name) ? "=" : "*") + "\t" + name + "\t" + genitive);
        }
        rows.add(0, "# " + names.size() + " names, " + changed + " changed, "
                    + (System.nanoTime() - start) / 1_000_000 + " ms");
        Files.write(Path.of("build/food-name-genitive.tsv"), rows, StandardCharsets.UTF_8);
    }
}
