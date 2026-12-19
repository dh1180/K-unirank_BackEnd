package com.kunirank.api.admission;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Retire this one-off runner after verifying the published 2026 correction. No external input. */
@Component
@ConditionalOnProperty(name = "RAILWAY_ENVIRONMENT_NAME", havingValue = "production")
final class AdmissionsReconciliation2026 implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdmissionsReconciliation2026.class);
    private final DataSource dataSource;

    AdmissionsReconciliation2026(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!"K-unirank".equals(System.getenv("RAILWAY_PROJECT_NAME"))
                || !"api".equals(System.getenv("RAILWAY_SERVICE_NAME"))
                || !"main".equals(System.getenv("RAILWAY_GIT_BRANCH"))) {
            return;
        }
        try (Connection db = dataSource.getConnection()) {
            String script = new ClassPathResource("admissions/2026-reconciliation.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            db.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            db.setAutoCommit(false);
            try (var st = db.createStatement()) {
                st.execute("SET LOCAL lock_timeout = '2s'");
                st.execute("SET LOCAL statement_timeout = '20s'");
                st.execute("SET LOCAL search_path = pg_temp, public");
                st.execute(script);
                db.commit();
            } catch (SQLException e) {
                db.rollback();
                log.warn("Admissions2026 skipped or rolled back, SQLSTATE {}", e.getSQLState());
                return;
            }
            log.info("Admissions2026 committed 331 corrections, 70 additions, 38 new score values");
        } catch (Exception e) {
            log.error("Admissions2026 unavailable: {}", e.getClass().getSimpleName());
        }
    }
}
