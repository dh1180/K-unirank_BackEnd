package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.AdmissionMetricResponse;
import com.kunirank.api.admission.dto.AdmissionResultResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies real scores25.mv.db archive matching rules without requiring Docker. */
class AdmissionArchive2025Test {
    private SingleConnectionDataSource ds;
    private JdbcTemplate live;
    private AdmissionArchive2025 archive;

    @BeforeEach
    void setUp() throws Exception {
        ds = new SingleConnectionDataSource("jdbc:h2:mem:archive_test_" + System.nanoTime() + ";MODE=PostgreSQL", "sa", "", true);
        live = new JdbcTemplate(ds);
        live.execute("""
                create table universities(
                    university_id bigint primary key,
                    name varchar(150) not null,
                    university_type varchar(100),
                    is_active boolean not null
                )""");
        live.execute("""
                create table recruitment_units(
                    recruitment_unit_id bigint primary key,
                    university_id bigint not null,
                    name varchar(200) not null,
                    college_name varchar(200) not null,
                    is_active boolean not null
                )""");
        live.execute("""
                create table admission_results(
                    result_id bigint primary key,
                    university_id bigint not null,
                    recruitment_unit_id bigint not null,
                    admission_year int not null
                )""");
        archive = new AdmissionArchive2025(live);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (archive != null) archive.close();
        if (ds != null) ds.destroy();
    }

    private static AdmissionResultResponse row2026(
            long id, long uid, String school, long unitId, String unit,
            String phase, String cat, String sel, String grp, String src,
            List<AdmissionMetricResponse> metrics) {
        return new AdmissionResultResponse(
                id, 2026, uid, school, unitId, unit, phase, cat, sel, grp,
                src, "https://example.com", 10, new BigDecimal("5.0"), 50,
                null, null, metrics, null, null, null, false
        );
    }

    @Test
    void matchesGachonKayaOsanYonseiAndBlocksAmbiguousCampusesOrDupUnits() {
        live.update("insert into universities values (3,'가천대학교','대학',true)");
        live.update("insert into universities values (2,'가야대학교','대학',true)");
        live.update("insert into universities values (14,'강원대학교','대학',true)");
        live.update("insert into universities values (165,'서영대학교','전문대학',true)");
        live.update("insert into universities values (224,'연세대학교','대학',true)");
        live.update("insert into universities values (239,'오산대학교','전문대학',true)");

        // 1. 가천대: orphan duplicate unit (2402 has 0 results, 11495 has 2026 result) + campus='글로벌' + '논술' vs '논술 전형'
        live.update("insert into recruitment_units values (2402, 3, '식품영양학과', '', true)");
        live.update("insert into recruitment_units values (11495, 3, '식품영양학과', '', true)");
        live.update("insert into admission_results values (1001, 3, 11495, 2026)");

        // 2. 가야대: 수시 일반전형 <-> 일반학생전형, 정시 (일반전형, '') <-> ('', '다군')
        live.update("insert into recruitment_units values (2001, 2, '간호학과', '', true)");
        live.update("insert into admission_results values (1002, 2, 2001, 2026)");
        live.update("insert into admission_results values (1003, 2, 2001, 2026)");

        // 3. 강원대(혼합 캠퍼스): 삼척 전용 안경광학과는 차단
        live.update("insert into recruitment_units values (3001, 14, '안경광학과', '', true)");
        live.update("insert into admission_results values (1004, 14, 3001, 2026)");

        // 4. 서영대 간호학과(광주·파주 이중 캠퍼스): 미표기는 차단, 파주캠퍼스 명시만 매칭
        live.update("insert into recruitment_units values (4001, 165, '간호학과', '', true)");
        live.update("insert into admission_results values (1005, 165, 4001, 2026)");
        live.update("insert into admission_results values (1006, 165, 4001, 2026)");

        // 5. 오산대: ('', '일반전형', '수시1차') <-> ('일반전형', '', '수시1차'), ('', '특성화고 전형', '수시1차') <-> ('특별전형', '특성화고', '수시1차')
        //    + GUIDE_AVERAGE/GUIDE_LOW <-> COLLEGE_STUDENT_GUIDE_AVERAGE/MINIMUM
        live.update("insert into recruitment_units values (5001, 239, 'AI반도체계열', '', true)");
        live.update("insert into admission_results values (1007, 239, 5001, 2026)");
        live.update("insert into admission_results values (1008, 239, 5001, 2026)");

        // 6. 연세대 정시: 일반전형[일반계열] <-> ('', '가군일반전형')
        live.update("insert into recruitment_units values (6001, 224, '경영학과', '', true)");
        live.update("insert into admission_results values (1009, 224, 6001, 2026)");

        var page = List.of(
                row2026(1001, 3, "가천대학교", 11495, "식품영양학과", "SUSI", "논술", "논술", "", "UNIVERSITY", List.of(
                        new AdmissionMetricResponse("STUDENT_GRADE_50_CUT", "등급", new BigDecimal("4.16")),
                        new AdmissionMetricResponse("STUDENT_GRADE_70_CUT", "등급", new BigDecimal("4.26"))
                )),
                row2026(1002, 2, "가야대학교", 2001, "간호학과", "SUSI", "학생부교과", "일반전형", "", "UNIVERSITY", List.of(
                        new AdmissionMetricResponse("STUDENT_GRADE_50_CUT", "등급", new BigDecimal("2.75")),
                        new AdmissionMetricResponse("STUDENT_GRADE_70_CUT", "등급", new BigDecimal("3.13"))
                )),
                row2026(1003, 2, "가야대학교", 2001, "간호학과", "JEONGSI", "수능", "일반전형", "", "UNIVERSITY", List.of(
                        new AdmissionMetricResponse("CSAT_KOREAN_PERCENTILE_70_CUT", "백분위", new BigDecimal("46.0")),
                        new AdmissionMetricResponse("CSAT_PERCENTILE_MEAN_70_CUT", "백분위", new BigDecimal("49.0"))
                )),
                row2026(1004, 14, "강원대학교", 3001, "안경광학과", "SUSI", "학생부교과", "일반전형", "", "UNIVERSITY", List.of(
                        new AdmissionMetricResponse("STUDENT_GRADE_50_CUT", "등급", new BigDecimal("5.30"))
                )),
                row2026(1005, 165, "서영대학교", 4001, "간호학과", "SUSI", "특별전형", "특성화고", "수시1차 · 주간", "PROCOLLEGE", List.of(
                        new AdmissionMetricResponse("COLLEGE_STUDENT_AVERAGE", "등급", new BigDecimal("3.80"))
                )),
                row2026(1006, 165, "서영대학교", 4001, "간호학과", "SUSI", "특별전형", "특성화고", "수시1차 · 주간 · 파주캠퍼스", "PROCOLLEGE", List.of(
                        new AdmissionMetricResponse("COLLEGE_STUDENT_AVERAGE", "등급", new BigDecimal("2.30")),
                        new AdmissionMetricResponse("COLLEGE_STUDENT_MINIMUM", "등급", new BigDecimal("2.90"))
                )),
                row2026(1007, 239, "오산대학교", 5001, "AI반도체계열", "SUSI", "", "일반전형", "수시1차", "UNIVERSITY", List.of(
                        new AdmissionMetricResponse("GUIDE_AVERAGE", "등급", new BigDecimal("6.10")),
                        new AdmissionMetricResponse("GUIDE_LOW", "등급", new BigDecimal("8.20"))
                )),
                row2026(1008, 239, "오산대학교", 5001, "AI반도체계열", "SUSI", "", "특성화고 전형", "수시1차", "UNIVERSITY", List.of(
                        new AdmissionMetricResponse("GUIDE_AVERAGE", "등급", new BigDecimal("5.50")),
                        new AdmissionMetricResponse("GUIDE_LOW", "등급", new BigDecimal("6.80"))
                )),
                row2026(1009, 224, "연세대학교", 6001, "경영학과", "JEONGSI", "수능", "일반전형[일반계열]", "", "UNIVERSITY", List.of(
                        new AdmissionMetricResponse("CSAT_KOREAN_PERCENTILE_70_CUT", "백분위", new BigDecimal("96.0"))
                ))
        );

        var ctx = new PreviousAdmission.Context(
                Map.of(),
                Set.of(1001L, 1002L, 1003L, 1004L, 1005L, 1006L, 1007L, 1008L, 1009L),
                Set.of(1008L),
                Set.of(1002L),
                Set.of(1003L, 1009L),
                Set.of(1003L, 1009L),
                Set.of(),
                Set.of(1005L, 1006L, 1007L, 1008L)
        );

        var out = archive.compare(page, ctx);

        // 1. 가천대: 50% cut null, 70% cut 4.88
        assertNull(out.get(0).metrics().get(0).previousValue());
        assertEquals(0, new BigDecimal("4.88").compareTo(out.get(0).metrics().get(1).previousValue()));

        // 2. 가야대 수시: 2.75 / 3.5
        assertEquals(0, new BigDecimal("2.75").compareTo(out.get(1).metrics().get(0).previousValue()));
        assertEquals(0, new BigDecimal("3.5").compareTo(out.get(1).metrics().get(1).previousValue()));

        // 3. 가야대 정시: 국어 70% 컷 37, 평백 70% 컷 null
        assertEquals(0, new BigDecimal("37").compareTo(out.get(2).metrics().get(0).previousValue()));
        assertNull(out.get(2).metrics().get(1).previousValue());

        // 4. 강원대 삼척 안경광학과: 차단(null)
        assertNull(out.get(3).metrics().get(0).previousValue());

        // 5. 서영대 간호학과: 미표기 차단(null), 파주캠퍼스 명시 시 파주 값(2.0 / 2.7)만 매칭!
        assertNull(out.get(4).metrics().get(0).previousValue());
        assertEquals(0, new BigDecimal("2").compareTo(out.get(5).metrics().get(0).previousValue()));
        assertEquals(0, new BigDecimal("2.7").compareTo(out.get(5).metrics().get(1).previousValue()));

        // 6. 오산대 일반전형 & 특성화고 전형: GUIDE <-> COLLEGE_STUDENT_GUIDE
        assertEquals(0, new BigDecimal("6.66").compareTo(out.get(6).metrics().get(0).previousValue()));
        assertEquals(0, new BigDecimal("8.6").compareTo(out.get(6).metrics().get(1).previousValue()));
        assertEquals(0, new BigDecimal("5.88").compareTo(out.get(7).metrics().get(0).previousValue()));
        assertEquals(0, new BigDecimal("6.93").compareTo(out.get(7).metrics().get(1).previousValue()));

        // 7. 연세대 경영학과 정시: non-null matched value from 가군일반전형
        assertNotNull(out.get(8).metrics().get(0).previousValue());

        // 8. If the second 가천대 식품영양학과 unit ALSO gets a 2026 result, matching MUST be blocked!
        live.update("insert into admission_results values (1099, 3, 2402, 2026)");
        var blocked = archive.compare(List.of(page.get(0)), ctx);
        assertNull(blocked.get(0).metrics().get(1).previousValue());
    }
}
