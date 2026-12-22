package pl.diabetes.calculator.photo.capture;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.stream.Collectors;

/** Minimal RFC 4180 CSV appending: UTF-8, fields with comma, quote or line break are quoted. */
final class Csv {

    private Csv() {
    }

    static String field(Object value) {
        String text = value == null ? "" : value.toString();
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    static String line(List<?> values) {
        return values.stream().map(Csv::field).collect(Collectors.joining(",")) + "\r\n";
    }

    /** Appends one row; writes the header first when the file does not exist yet. */
    static synchronized void append(Path file, List<String> header, List<?> row) throws IOException {
        boolean isNew = !Files.exists(file);
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                                                     StandardOpenOption.APPEND)) {
            if (isNew) {
                writer.write(line(header));
            }
            writer.write(line(row));
        }
    }
}
