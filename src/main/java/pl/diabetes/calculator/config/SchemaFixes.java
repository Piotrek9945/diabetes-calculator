package pl.diabetes.calculator.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Schema changes {@code ddl-auto: update} does not make. Hibernate created {@code health_record.type} with a CHECK
 * constraint listing the enum values of that time, and never updates it; new {@code HealthRecordType} values would
 * then fail to save. Dropping it is safe to repeat (the enum still limits the values in Java). It also never changes a
 * column type: food carbs have one decimal place since 22.12.2026 (repeating the change is harmless).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SchemaFixes implements ApplicationRunner {

    static final String DROP_HEALTH_RECORD_TYPE_CHECK =
            "ALTER TABLE IF EXISTS health_record DROP CONSTRAINT IF EXISTS health_record_type_check";

    static final List<String> DECIMAL_CARBS = List.of(
            "ALTER TABLE IF EXISTS food ALTER COLUMN carbs TYPE double precision",
            "ALTER TABLE IF EXISTS meal_history ALTER COLUMN carbs TYPE double precision");

    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        for (String sql : DECIMAL_CARBS) {
            try {
                jdbc.execute(sql);
            } catch (RuntimeException e) {
                log.error("Schema: could not run '{}': {}", sql, e.getMessage());
            }
        }
        try {
            jdbc.execute(DROP_HEALTH_RECORD_TYPE_CHECK);
            log.info("Schema: health_record_type_check dropped if it existed");
        } catch (RuntimeException e) {
            log.warn("Schema: could not drop health_record_type_check: {}", e.getMessage());
        }
    }
}
