package com.freesia.system.notification.internal.template.query;

import com.freesia.system.TestInfrastructure;
import com.freesia.system.brand.api.ProductNames;
import com.freesia.system.notification.internal.template.dto.TemplateFilter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuiltinPageTest {
    @Test void onlyVisibleBuiltinsShareOneFreshSnapshotEvenOnMixedPages() {
        var env = TestInfrastructure.isolated();
        var source = new DriverManagerDataSource(env.url(), env.username(), env.password());
        var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration/en").load();
        flyway.migrate();
        var db = JdbcClient.create(source);
        var reads = new AtomicInteger();
        var builtins = new BuiltinTemplates(flyway, () -> {
            int revision = reads.incrementAndGet();
            if (revision == 2) throw new IllegalStateException("Unavailable");
            return new ProductNames.Snapshot("花" + revision, "Flower" + revision);
        });
        var queries = new TemplateQueries(db, builtins);
        var both = filter(1, 2, null);
        var page = queries.page(both);
        assertThat(reads.get()).isOne();
        assertThat(page.records()).hasSize(2).allSatisfy(t -> {
            assertThat(t.content()).isNull();
            assertThat(t.subject()).isEqualTo(("en".equals(t.language()) ? "Flower1" : "花1") + " — " + t.name());
        });

        assertThat(queries.page(filter(2, 2, null)).records()).isEmpty();
        db.sql("""
                INSERT INTO freesia.mail_template(name,purpose,language,subject,content,enabled)
                VALUES ('Override','LOGIN_CODE','en','Custom subject','<p>{{code}} / {{validityMinutes}}</p>',true)
                """).update();
        assertThat(queries.page(filter(1, 1, "en")).records()).singleElement()
                .satisfies(t -> assertThat(t.subject()).isEqualTo("Custom subject"));
        assertThat(reads.get()).isOne();
        assertThatThrownBy(() -> queries.page(both)).isInstanceOf(IllegalStateException.class).hasMessage("Unavailable");
        var retry = queries.page(both);
        assertThat(retry.total()).isEqualTo(3);
        assertThat(retry.records().getFirst().subject()).isEqualTo("Custom subject");
        assertThat(retry.records().getLast().subject()).startsWith("Flower3 — ");
        assertThat(queries.page(filter(2, 2, null)).records()).singleElement()
                .satisfies(t -> assertThat(t.subject()).startsWith("花4 — "));
        assertThat(reads.get()).isEqualTo(4);
    }

    private static TemplateFilter filter(int page, int size, String language) {
        return new TemplateFilter(page, size, null, "LOGIN_CODE", language, null, null, null, null, null, null, null);
    }
}
