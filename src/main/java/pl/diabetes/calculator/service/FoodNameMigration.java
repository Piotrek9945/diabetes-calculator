package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pl.diabetes.calculator.cache.FoodCache;

/**
 * One-time move of the food names from column {@code food.name} ({@code "jajko / jajo"}) into table
 * {@code food_name}, one row per name in the written order (AD-22). Hibernate ({@code ddl-auto: update}) creates
 * {@code food_name} but never drops a column, so this splits the old column on "/" and drops it, in one transaction.
 * Runs at start-up before {@link FoodImporter}; once the column is gone it does nothing.
 */
@Component
@Profile("prod")
@Order(0)
@RequiredArgsConstructor
@Slf4j
public class FoodNameMigration implements ApplicationRunner {

    static final String HAS_NAME_COLUMN = """
            select count(*) from information_schema.columns
            where table_schema = current_schema() and table_name = 'food' and column_name = 'name'""";

    /** Parts of the old name, trimmed, inner spaces collapsed, empty ones left out, positions from 0 without gaps. */
    static final String COPY_NAMES = """
            insert into food_name (food_id, position, name)
            select f.id, row_number() over (partition by f.id order by t.ord) - 1,
                   regexp_replace(trim(t.part), '\\s+', ' ', 'g')
            from food f
            cross join lateral unnest(string_to_array(f.name, '/')) with ordinality as t(part, ord)
            where trim(t.part) <> ''
              and not exists (select 1 from food_name n where n.food_id = f.id)""";

    static final String DROP_NAME_COLUMN = "alter table food drop column name";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final FoodCache foodCache;

    @Override
    public void run(ApplicationArguments args) {
        try {
            migrate();
        } catch (RuntimeException e) {
            log.error("Moving food names into table food_name failed; it is tried again at the next start", e);
        }
    }

    void migrate() {
        Integer columns = jdbcTemplate.queryForObject(HAS_NAME_COLUMN, Integer.class);
        if (columns == null || columns == 0) {
            return;
        }
        Integer copied = transactionTemplate.execute(status -> {
            int rows = jdbcTemplate.update(COPY_NAMES);
            jdbcTemplate.execute(DROP_NAME_COLUMN);
            return rows;
        });
        log.info("Moved food names into table food_name: {} names; column food.name dropped", copied);
        foodCache.refresh();
    }
}
