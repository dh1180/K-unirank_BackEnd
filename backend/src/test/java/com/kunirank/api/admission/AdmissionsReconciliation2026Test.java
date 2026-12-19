package com.kunirank.api.admission;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.containers.PostgreSQLContainer;

class AdmissionsReconciliation2026Test {
    @Test
    void rejectsDriftAndAppliesOnceToSyntheticAdmissions() throws Exception {
        String sql = new ClassPathResource("admissions/2026-reconciliation.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        try (var pg = new PostgreSQLContainer<>("postgres:16-alpine")) {
            pg.start();
            try (var con = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                    var st = con.createStatement()) {
                st.execute("""
                    CREATE TABLE recruitment_units(recruitment_unit_id bigserial PRIMARY KEY, name text,
                        college_name text, is_active boolean, campus_id bigint, university_id bigint);
                    CREATE TABLE admission_sources(source_id bigserial PRIMARY KEY, source_type text, source_url text,
                        document_title text, collected_at timestamp, checksum text, university_id bigint, admission_year int);
                    CREATE TABLE admission_results(result_id bigserial PRIMARY KEY, university_id bigint, recruitment_unit_id bigint,
                        admission_year int, admission_phase text, selection_category text, selection_name text, recruitment_group text,
                        source_id bigint, recruitment_count int, applicant_count int, registered_count int, competition_rate numeric(10,3));
                    CREATE TABLE admission_metrics(metric_id bigserial PRIMARY KEY, result_id bigint, metric_code text, unit text,
                        value numeric(12,5), UNIQUE(result_id,metric_code));
                    """);
                assertEquals("P2026", assertThrows(SQLException.class, () -> st.execute(sql)).getSQLState());
                // A fixture with synthetic results and only the five prior scores used in corrections.
                // Keep the final count, value and provenance assertions of the real transaction.
                String synthetic = sql.substring(0, sql.indexOf("    IF NOT ("))
                        + sql.substring(sql.indexOf("    CREATE TEMP TABLE cited"));
                int idx = synthetic.indexOf("    IF (SELECT count(*) FROM revised");
                String fixture = synthetic.substring(0, idx) + """
                    INSERT INTO admission_results(result_id,university_id,recruitment_unit_id,admission_year,
                        recruitment_count,source_id) SELECT rid,coalesce(school,179),uid,2026,999,99
                        FROM revised LEFT JOIN cited USING(k);
                    INSERT INTO admission_metrics VALUES
                        (589917,190680,'STUDENT_GRADE_MEAN','GRADE',6.33),
                        (589918,190691,'STUDENT_GRADE_MEAN','GRADE',6.01),
                        (589919,190635,'COLLEGE_STUDENT_AVERAGE','등급',5.66),
                        (589920,190606,'COLLEGE_STUDENT_AVERAGE','등급',6.33),
                        (589921,190612,'COLLEGE_STUDENT_AVERAGE','등급',6.01);
                    """ + synthetic.substring(idx);
                fixture = fixture.replace("    INSERT INTO public.recruitment_units", """
                    INSERT INTO recruitment_units(recruitment_unit_id,university_id)
                        SELECT DISTINCT uid,school FROM added JOIN cited USING(k) WHERE uid IS NOT NULL;
                    INSERT INTO public.recruitment_units""");
                con.setAutoCommit(false);
                st.execute(fixture);
                con.commit();
                try (var rs = st.executeQuery("""
                    SELECT count(*), count(*) FILTER(WHERE university_id=69),
                        count(*) FILTER(WHERE recruitment_count IS NULL AND applicant_count IS NULL),
                        (SELECT count(*) FROM admission_metrics),
                        (SELECT value FROM admission_metrics WHERE result_id=190635)
                    FROM admission_results
                    """)) {
                    assertTrue(rs.next());
                    assertEquals(401,rs.getInt(1));
                    assertEquals(20,rs.getInt(2));
                    assertEquals(167,rs.getInt(3));
                    assertEquals(41,rs.getInt(4));
                    assertEquals(5.56,rs.getDouble(5),0.0001);
                }
                assertEquals("P2026", assertThrows(SQLException.class, () -> st.execute(sql)).getSQLState());
                con.rollback();
            }
        }
    }
}
