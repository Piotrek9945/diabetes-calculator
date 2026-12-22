package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Reading the benchmark meals from labels.csv, with the optional user_input column (no AI calls).
 */
class PhotoBenchmarkLabelsTest {

    @TempDir
    Path dir;

    private void photos(String... names) throws Exception {
        for (String name : names) {
            Files.write(dir.resolve(name), new byte[]{1});
        }
    }

    @Test
    void takesTheFirstMealsWithTheirUserInput() throws Exception {
        Files.writeString(dir.resolve("labels.csv"), """
                file,carbs_g,kcal,mass_g,fat_g,protein_g,split,usable,user_input
                a.png,23.8,134,200,1.0,2.0,test,yes,"pierogi ruskie, śmietana i ""okrasa\"""
                b.png,21,98,150,1.0,2.0,test,yes,
                c.png,30,200,180,1.0,2.0,test,yes
                d.png,5,40,90,1.0,2.0,train,no,zupa
                """);
        photos("a.png", "b.png", "c.png"); // d.png is beyond the limit, so its missing photo does not matter

        assertThat(PhotoBenchmarkTest.readLabels(dir, 3)).containsExactly(
                new PhotoBenchmarkTest.Label("a.png", 23.8, 134, "pierogi ruskie, śmietana i \"okrasa\""),
                new PhotoBenchmarkTest.Label("b.png", 21, 98, ""),
                new PhotoBenchmarkTest.Label("c.png", 30, 200, "")); // short row = no user input
        assertThat(PhotoBenchmarkTest.readLabels(dir, Integer.MAX_VALUE)).hasSize(4);
    }

    @Test
    void withoutUserInputColumnThereIsNoUserInput() throws Exception {
        Files.writeString(dir.resolve("labels.csv"), "file,carbs_g,kcal\na.png,10,50\n");
        photos("a.png");

        assertThat(PhotoBenchmarkTest.readLabels(dir, 40))
                .containsExactly(new PhotoBenchmarkTest.Label("a.png", 10, 50, ""));
    }

    @Test
    void readsTheOptionalSidePhoto() throws Exception {
        Files.writeString(dir.resolve("labels.csv"), """
                file,side_file,carbs_g,kcal,user_input
                a.jpg,a-side.jpg,33,154,Chleb
                b.jpg,,10,50,
                """);
        photos("a.jpg", "a-side.jpg", "b.jpg");

        assertThat(PhotoBenchmarkTest.readLabels(dir, 40)).containsExactly(
                new PhotoBenchmarkTest.Label("a.jpg", 33, 154, "Chleb", "a-side.jpg"),
                new PhotoBenchmarkTest.Label("b.jpg", 10, 50, "", ""));
    }

    @Test
    void missingSidePhotoFails() throws Exception {
        Files.writeString(dir.resolve("labels.csv"), "file,side_file,carbs_g,kcal\na.jpg,a-side.jpg,10,50\n");
        photos("a.jpg");

        assertThatThrownBy(() -> PhotoBenchmarkTest.readLabels(dir, 40))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("a-side.jpg");
    }

    @Test
    void missingPhotoFails() throws Exception {
        Files.writeString(dir.resolve("labels.csv"), "file,carbs_g,kcal,user_input\na.png,10,50,chleb\n");

        assertThatThrownBy(() -> PhotoBenchmarkTest.readLabels(dir, 40))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("a.png");
    }

    @Test
    void missingColumnFails() throws Exception {
        Files.writeString(dir.resolve("labels.csv"), "file,kcal\na.png,50\n");

        assertThatThrownBy(() -> PhotoBenchmarkTest.readLabels(dir, 40))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("carbs_g");
    }
}
