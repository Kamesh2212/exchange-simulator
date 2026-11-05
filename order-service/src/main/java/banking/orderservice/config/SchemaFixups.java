package banking.orderservice.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Idempotent schema corrections that {@code ddl-auto: update} cannot make by itself.
 *
 * Hibernate renders {@code @Enumerated(STRING)} columns with a CHECK constraint listing the
 * enum values that existed when the table was first created. {@code update} never refreshes
 * that constraint, so adding a status (e.g. PENDING_CANCEL) makes every write of the new
 * value fail on an existing database. Valid values are enforced by the Java enum instead.
 *
 * TODO: replace ddl-auto + this class with versioned Flyway migrations.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SchemaFixups implements ApplicationRunner {

    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        for (String constraint : new String[]{"orders_status_check", "orders_order_type_check", "orders_side_check"}) {
            try {
                jdbc.execute("ALTER TABLE orders DROP CONSTRAINT IF EXISTS " + constraint);
            } catch (Exception e) {
                log.warn("Could not drop constraint {}: {}", constraint, e.getMessage());
            }
        }
    }
}
