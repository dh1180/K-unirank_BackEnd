package com.kunirank.api.admission;

import com.kunirank.api.admission.entity.*;
import com.kunirank.api.admission.repository.*;
import com.kunirank.api.university.entity.University;
import com.kunirank.api.university.repository.UniversityRepository;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class AdmissionApiIntegrationTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired UniversityRepository schools;
    @Autowired RecruitmentUnitRepository units;
    @Autowired AdmissionSourceRepository sources;
    @Autowired AdmissionResultRepository results;
    @Autowired AdmissionMetricRepository metrics;

    private University university;
    private AdmissionSource source;

    @BeforeEach
    void setUp() {
        metrics.deleteAll();
        results.deleteAll();
        sources.deleteAll();
        units.deleteAll();
        schools.deleteAll();
        university = schools.save(new University("새빛대학교", "서울", true));
        source = sources.save(new AdmissionSource(university, 2026, "ADIGA", "https://example.com/adiga"));
    }

    private AdmissionResult add(String name, String category, String selection,
                                String grade50, String grade70) {
        RecruitmentUnit unit = units.save(new RecruitmentUnit(university, name, "", true));
        AdmissionResult item = results.save(new AdmissionResult(
                source, university, unit, 2026, "SUSI", category, selection
        ));
        if (grade50 != null) {
            metrics.save(new AdmissionMetric(item, "STUDENT_GRADE_50_CUT", new BigDecimal(grade50), "등급"));
        }
        if (grade70 != null) {
            metrics.save(new AdmissionMetric(item, "STUDENT_GRADE_70_CUT", new BigDecimal(grade70), "등급"));
        }
        return item;
    }

    @Test void quarantinesSuspiciousMetricsInPublicFilterAndAllModeWithoutDeletingSources() throws Exception {
        var sentinel=add("의심평백", "수능", "일반",null,null);
        metrics.save(new AdmissionMetric(sentinel,"CSAT_PERCENTILE_MEAN_70_CUT",new BigDecimal("99.99"),"백분위"));
        var low=add("반복평백", "수능", "일반",null,null);
        metrics.save(new AdmissionMetric(low,"CSAT_PERCENTILE_MEAN_70_CUT",BigDecimal.ONE,"백분위"));
        add("등급오류", "학생부교과", "일반","10","99.99");
        var normal=add("정상자료", "수능", "일반","3.00",null);
        metrics.save(new AdmissionMetric(normal,"CSAT_PERCENTILE_MEAN_70_CUT",new BigDecimal("99.99"),"백분위"));
        metrics.save(new AdmissionMetric(normal,"CSAT_KOREAN_PERCENTILE_70_CUT",new BigDecimal("100"),"백분위"));
        mvc.perform(get("/api/v1/admissions/results").param("year","2026"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(1))
            .andExpect(jsonPath("$.items[0].metrics.length()").value(2))
            .andExpect(jsonPath("$.items[0].metrics[0].code").value("CSAT_KOREAN_PERCENTILE_70_CUT"))
            .andExpect(jsonPath("$.items[0].metrics[0].value").value(100));
        mvc.perform(get("/api/v1/admissions/results").param("year","2026").param("metrics","all"))
            .andExpect(jsonPath("$.totalCount").value(4))
            .andExpect(jsonPath("$.items[*].metrics[?(@.code=='CSAT_PERCENTILE_MEAN_70_CUT')]").isEmpty());
        org.junit.jupiter.api.Assertions.assertEquals(4,results.count());
        org.junit.jupiter.api.Assertions.assertEquals(7,metrics.count());
    }

    @Test
    void excludesOnlyExactDoubleOneCutForNonProfessionalMajors() throws Exception {
        add("정제대상학과", "학생부교과", "일반", "1.00", "1.0");
        add("정상학과", "학생부교과", "일반", "1.0", "1.25");
        add("의예과", "학생부교과", "일반", "1", "1.00");
        add("약학과", "학생부교과", "일반", "1.0", "1.0");
        add("치위생학과", "학생부교과", "일반", "1.0", "1.0");

        mvc.perform(get("/api/v1/admissions/results").param("year", "2026"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(3))
                .andExpect(jsonPath("$.items[0].universityName").value("새빛대학교"));
        // Source results are not deleted; only the public API excludes them.
        org.junit.jupiter.api.Assertions.assertEquals(5, results.count());
    }

    @Test
    void metricsAllRetainsUnpublishedButNeverRevealsInvalidDoubleOne() throws Exception {
        add("둘다1학과", "학생부교과", "일반", "1", "1");
        add("일부공개학과", "학생부교과", "일반", "1", null);
        AdmissionResult referenceOnly = add("참고값학과", "학생부교과", "일반", null, null);
        metrics.save(new AdmissionMetric(referenceOnly,
                "CSAT_PERCENTILE_REFERENCE_MEAN_70_CUT", new BigDecimal("85"), "백분위"));
        add("지표없음학과", "학생부교과", "일반", null, null);

        mvc.perform(get("/api/v1/admissions/results").param("year", "2026"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].metrics[0].code").value("STUDENT_GRADE_50_CUT"));

        mvc.perform(get("/api/v1/admissions/results").param("year", "2026")
                        .param("metrics", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(3))
                .andExpect(jsonPath("$.items[?(@.recruitmentUnitName=='참고값학과')].metrics").isArray());
    }

    @Test
    void supportsSourcePhaseTrackAndSearchAndNewestYear() throws Exception {
        add("컴퓨터공학과", "학생부교과", "일반", "2.1", "2.4");
        add("소프트웨어학과", "학생부종합", "종합", "2.5", "2.7");
        mvc.perform(get("/api/v1/admissions/results")
                        .param("kind", "four").param("track", "student").param("q", "컴퓨터"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedYear").value(2026))
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].recruitmentUnitName").value("컴퓨터공학과"));

        mvc.perform(get("/api/v1/admissions/results").param("kind", "college"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void unitDetailUsesOriginalIdAndReturns404ForUnknownUnit() throws Exception {
        AdmissionResult item = add("산업공학과", "학생부교과", "일반", "2.2", "2.3");
        mvc.perform(get("/api/v1/admissions/units/" + item.getUnit().getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].id").value(item.getId()));

        mvc.perform(get("/api/v1/admissions/units/999999"))
                .andExpect(status().isNotFound());
    }

    @Test
    void universityAdmissionsOnlyReturnsSpecifiedActiveUniversityAndValidCuts() throws Exception {
        add("제외학과", "학생부교과", "일반", "1.0", "1.00");
        AdmissionResult kept = add("유지학과", "학생부교과", "일반", "1.0", "1.8");
        University other = schools.save(new University("다른대학교", "부산", true));
        AdmissionSource otherSource = sources.save(new AdmissionSource(
                other, 2026, "ADIGA", "https://example.com/other"));
        RecruitmentUnit otherUnit = units.save(new RecruitmentUnit(other, "간호학과", "", true));
        AdmissionResult otherResult = results.save(new AdmissionResult(
                otherSource, other, otherUnit, 2026, "SUSI", "학생부교과", "일반"));
        metrics.save(new AdmissionMetric(otherResult,
                "STUDENT_GRADE_70_CUT", new BigDecimal("2.3"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/{id}", university.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].id").value(kept.getId()));

        mvc.perform(get("/api/v1/admissions/universities/{id}", university.getId())
                        .param("year", "2025"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));

        mvc.perform(get("/api/v1/admissions/universities/999999"))
                .andExpect(status().isNotFound());
    }

    @Test
    void universitySearchCombinesFiltersBeforePaginationAndRetainsMetricMode() throws Exception {
        add("컴퓨터공학과", "학생부교과", "일반", "2.1", "2.4");
        add("컴퓨터공학과", "학생부종합", "종합", "2.5", "2.7");
        add("컴퓨터공학과", "학생부교과", "미공개", null, null);
        add("간호학과", "학생부교과", "일반", "2.2", "2.6");

        mvc.perform(get("/api/v1/admissions/universities/{id}", university.getId())
                        .param("q", "컴퓨터").param("phase", "SUSI")
                        .param("track", "student").param("year", "2026").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].recruitmentUnitName").value("컴퓨터공학과"));
        mvc.perform(get("/api/v1/admissions/universities/{id}", university.getId())
                        .param("q", "컴퓨터").param("track", "student")
                        .param("metrics", "all").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get("/api/v1/admissions/universities/{id}", university.getId())
                        .param("q", "컴퓨터").param("phase", "JEONGSI"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
        mvc.perform(get("/api/v1/admissions/universities/{id}", university.getId())
                        .param("q", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void multiWordSearchMatchesAllFieldsBeforeCountingAndPaging() throws Exception {
        add("컴퓨터공학과", "학생부교과", "지역인재", "2.1", "2.3");
        add("컴퓨터교육과", "학생부교과", "지역인재", "2.2", "2.4");
        add("컴퓨터학과", "학생부교과", "지역인재", null, null);
        add("컴퓨터공학과", "학생부종합", "지역인재", "2.1", "2.3");
        add("컴퓨터공학과", "학생부교과", "일반", "2.1", "2.3");
        add("간호학과", "학생부교과", "지역인재", "2.1", "2.3");

        mvc.perform(get("/api/v1/admissions/results")
                        .param("q", "  새빛  컴퓨터\t교과　지역  ").param("size", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedYear").value(2026))
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/v1/admissions/universities/{id}", university.getId())
                        .param("q", "지역 교과 컴퓨터").param("metrics", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(3));
        mvc.perform(get("/api/v1/admissions/results").param("q", "컴퓨터 간호"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void multiWordSearchKeepsLiteralWildcardsAndCaseInsensitiveMatches() throws Exception {
        add("AI_100%학과", "학생부교과", "일반", "2.1", "2.3");
        add("AIx1000학과", "학생부교과", "일반", "2.1", "2.3");
        mvc.perform(get("/api/v1/admissions/results").param("q", "새빛 ai_ 100%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].recruitmentUnitName").value("AI_100%학과"));
    }

    private AdmissionResult regularPair(University school, AdmissionSource src, String name) {
        var unit = units.save(new RecruitmentUnit(school, name, "", true));
        var result = results.save(new AdmissionResult(src, school, unit, 2026, "JEONGSI", "수능", "일반전형"));
        for (int cut : new int[]{50, 70}) {
            metrics.save(new AdmissionMetric(result, "CSAT_CONVERTED_SCORE_" + cut + "_CUT", BigDecimal.ONE, "점"));
        }
        return result;
    }

    @Test
    void heldScoresAreExcludedBeforePaginationOnlyInPublicMode() throws Exception {
        // Testcontainers database. Exercise both known school IDs and an unaffected one.
        regularPair(university, source, "일반대학과");
        for (long schoolId : new long[]{36L, 39L}) {
            jdbc.update("insert into universities (university_id,name,is_active,created_at,updated_at) " +
                    "values (?, ?, true, current_timestamp, current_timestamp)", schoolId, "시험대학" + schoolId);
            var school = schools.findById(schoolId).orElseThrow();
            var src = sources.save(new AdmissionSource(school, 2026, "ADIGA", "https://example.com/" + schoolId));
            var held = regularPair(school, src, "가보류학과");
            metrics.save(new AdmissionMetric(held, "CSAT_PERCENTILE_REFERENCE_MEAN_50_CUT",
                    BigDecimal.valueOf(65), "백분위"));
            var mixed = regularPair(school, src, "나공개학과");
            metrics.save(new AdmissionMetric(mixed, "CSAT_MATH_PERCENTILE_70_CUT",
                    BigDecimal.valueOf(72), "백분위"));
            var recruited = regularPair(school, src, "다모집학과");
            jdbc.update("update admission_results set recruitment_count=1 where result_id=?", recruited.getId());
            var competed = regularPair(school, src, "라경쟁학과");
            jdbc.update("update admission_results set competition_rate=1.2 where result_id=?", competed.getId());
            if (schoolId == 36L) {
                jdbc.update("update admission_results set competition_rate=0, recruitment_count=0 where result_id=?",
                        held.getId());
            }
            String schoolPath = "/api/v1/admissions/universities/" + schoolId;
            mvc.perform(get(schoolPath).param("size", "1").param("metrics", "public"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalCount").value(3))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.items[0].id").value(mixed.getId()));
            mvc.perform(get(schoolPath).param("metrics", "all"))
                    .andExpect(jsonPath("$.totalCount").value(4))
                    .andExpect(jsonPath("$.items[0].id").value(held.getId()));
            String unitPath = "/api/v1/admissions/units/" + held.getUnit().getId();
            mvc.perform(get(unitPath)).andExpect(jsonPath("$.totalCount").value(0));
            mvc.perform(get(unitPath).param("metrics", "all")).andExpect(jsonPath("$.totalCount").value(1));
        }
        mvc.perform(get("/api/v1/admissions/results").param("year","2026"))
                .andExpect(jsonPath("$.totalCount").value(7));
        mvc.perform(get("/api/v1/admissions/results").param("q","가보류학과"))
                .andExpect(jsonPath("$.totalCount").value(0));
        mvc.perform(get("/api/v1/admissions/results").param("metrics","all"))
                .andExpect(jsonPath("$.totalCount").value(9));
        org.junit.jupiter.api.Assertions.assertEquals(9, results.count());
    }

    @Test
    void rankOnlyRowsCannotPassTheScoreFilter() throws Exception {
        var rankOnly = add("대기학과", "교과", "일반", null, null);
        var withGrade = add("성적학과", "교과", "일반", "2.1", "2.8");
        metrics.save(new AdmissionMetric(rankOnly,"ADMISSION_RESERVE_RANK",BigDecimal.valueOf(51),"번"));
        metrics.save(new AdmissionMetric(withGrade,"ADMISSION_FINAL_RANK",BigDecimal.valueOf(100),"위"));
        mvc.perform(get("/api/v1/admissions/results").param("metrics","public"))
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].finalRank").value(100))
                .andExpect(jsonPath("$.items[0].metrics.length()").value(2));
        mvc.perform(get("/api/v1/admissions/results").param("q","대기학과").param("metrics","all"))
                .andExpect(jsonPath("$.items[0].reserveRank").value(51))
                .andExpect(jsonPath("$.items[0].metrics").isEmpty());
    }

    @Test
    void rejectsInvalidPageInputs() throws Exception {
        mvc.perform(get("/api/v1/admissions/results").param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admissions/results").param("page", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void inputWildcardsAreEscaped() throws Exception {
        add("데이터사이언스학과", "학생부교과", "일반", "2.1", "2.5");
        mvc.perform(get("/api/v1/admissions/results").param("year", "2026").param("q", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void publishedRowsReachSearchSchoolAndUnitWithIdenticalFilters() throws Exception {
        jdbc.update("insert into universities (university_id,name,is_active,created_at,updated_at) " +
                "values (30, '경북과학대학교', true, current_timestamp, current_timestamp)");
        mvc.perform(get("/api/v1/admissions/results").param("q","경북과학대 간호학과").param("kind","college"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.selectedYear").value(2026))
                .andExpect(jsonPath("$.totalCount").value(7));
        mvc.perform(get("/api/v1/admissions/universities/30").param("year","2026").param("metrics","all")
                        .param("size","20").param("page","2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(53))
                .andExpect(jsonPath("$.items.length()").value(13)).andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get("/api/v1/admissions/units/2026003001").param("year","2026"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(7));
        mvc.perform(get("/api/v1/admissions/units/2026003001").param("year","2025"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(0));
    }

    private AdmissionResult historical(AdmissionSource previous, RecruitmentUnit unit, String name, String value) {
        var old = results.save(new AdmissionResult(previous, university, unit, 2025, "SUSI", "학생부교과", name));
        metrics.save(new AdmissionMetric(old, "STUDENT_GRADE_70_CUT", new BigDecimal(value), "등급"));
        return old;
    }

    @Test void comparesOnlyTheSameUnitTrackYearGroupAndMetric() throws Exception {
        var current = add("경영학과", "학생부교과", "지역균형전형", "1.71", "1.80");
        var previous = sources.save(new AdmissionSource(university, 2025, "ADIGA", "https://example.com/2025"));
        var old = historical(previous, current.getUnit(), "학생부교과(지역 균형전형)", "1.82");
        historical(previous, current.getUnit(), "농어촌학생", "3.25");
        historical(previous, units.save(new RecruitmentUnit(university, "경영학과", "다른 캠퍼스", true)),
                "지역균형전형", "3.40");
        var differentGroup = historical(previous, current.getUnit(), "지역균형전형", "2.50");
        jdbc.update("update admission_results set recruitment_group='야간' where result_id=?", differentGroup.getId());

        for (String url : java.util.List.of("/api/v1/admissions/results",
                "/api/v1/admissions/universities/" + university.getId(),
                "/api/v1/admissions/units/" + current.getUnit().getId())) {
            mvc.perform(get(url).param("year", "2026").param("size", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalCount").value(1))
                    .andExpect(jsonPath("$.items[0].metrics[0].previousValue").doesNotExist())
                    .andExpect(jsonPath("$.items[0].metrics[1].value").value(1.80))
                    .andExpect(jsonPath("$.items[0].metrics[1].previousValue").value(1.82));
        }
        mvc.perform(get("/api/v1/admissions/results").param("year", "2025").param("q", "지역 균형전형 학생부교과("))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(old.getId()))
                .andExpect(jsonPath("$.items[0].sourceUrl").value("https://example.com/2025"))
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").doesNotExist());
        historical(previous, current.getUnit(), "지역균형전형", "1.92");
        mvc.perform(get("/api/v1/admissions/results").param("size", "1"))
                .andExpect(jsonPath("$.selectedYear").value(2026))
                .andExpect(jsonPath("$.items[0].metrics[1].previousValue").doesNotExist());
    }

    @Test void doesNotMixScalesOrCompareQuarantinedGrades() throws Exception {
        var current = add("경영학부", "학생부교과", "일반", "2.50", "2.75");
        var previous = sources.save(new AdmissionSource(university, 2025, "ADIGA", "https://example.com/2025"));
        var old = historical(previous, current.getUnit(), "일반", "1.00");
        metrics.save(new AdmissionMetric(old, "STUDENT_GRADE_50_CUT", BigDecimal.ONE, "등급"));
        mvc.perform(get("/api/v1/admissions/results").param("year", "2026"))
                .andExpect(jsonPath("$.items[0].metrics[*].previousValue").isEmpty());

        var another = add("미디어학부", "학생부교과", "일반", null, null);
        var older = historical(previous, another.getUnit(), "일반", "3.15");
        metrics.save(new AdmissionMetric(another, "COLLEGE_CSAT_MEAN", new BigDecimal("75"), "백분위"));
        metrics.save(new AdmissionMetric(older, "COLLEGE_CSAT_MEAN", new BigDecimal("3"), "등급"));
        for (var row : java.util.List.of(another, older)) {
            metrics.save(new AdmissionMetric(row, "CSAT_CONVERTED_SCORE_70_CUT", new BigDecimal("621"), "점"));
        }
        mvc.perform(get("/api/v1/admissions/results").param("year", "2026").param("q", "미디어"))
                .andExpect(jsonPath("$.items[0].metrics.length()").value(2))
                .andExpect(jsonPath("$.items[0].metrics[*].previousValue").isEmpty());
    }

    @Test void servesTheReadOnlyArchiveAndStopsWhenThePrimaryYearExists() throws Exception {
        sources.deleteAll();
        schools.deleteAll();
        jdbc.update("""
            insert into universities (university_id,name,is_active,created_at,updated_at)
            values (41,'경희대학교',true,now(),now()),(7,'가톨릭상지대학교',true,now(),now()),
                   (285,'중앙대학교',true,now(),now())
            """);
        university=schools.findById(41L).orElseThrow();
        source=sources.save(new AdmissionSource(university,2026,"ADIGA","https://example.com/2026"));
        var fresh=add("경영학과","학생부교과","지역균형전형","1.75","1.85");
        mvc.perform(get("/api/v1/admissions/results").param("year","2026").param("q","경희 경영학과"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").value(1.78))
                .andExpect(jsonPath("$.items[0].metrics[1].previousValue").value(1.82));
        mvc.perform(get("/api/v1/admissions/units/{id}",fresh.getUnit().getId()).param("year","2025"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(10)) // 경희대 경영학과 2025학년도 수시 6개, 정시 4개 전형
                .andExpect(jsonPath("$.items[0].recruitmentUnitId").value(fresh.getUnit().getId()));
        mvc.perform(get("/api/v1/admissions/universities/285").param("year","2025")
                        .param("q","경영학부(경영학전공)").param("track","student"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].recruitmentCount").value(46))
                .andExpect(jsonPath("$.items[0].metrics[3].value").value(1.80));
        add("경영회계계열","학생부교과","지역균형전형","1.84","1.89");
        mvc.perform(get("/api/v1/admissions/results").param("year","2026").param("q","경희 경영회계계열"))
                .andExpect(jsonPath("$.items[0].metrics[1].previousValue").doesNotExist());
        var cau=schools.findById(285L).orElseThrow();
        var cauSource=sources.save(new AdmissionSource(cau,2026,"UNIVERSITY","https://admission.cau.ac.kr/"));
        var business=units.save(new RecruitmentUnit(cau,"경영학부(경영학전공)","",true));
        var result=results.save(new AdmissionResult(cauSource,cau,business,2026,"SUSI","학생부교과","지역균형전형"));
        metrics.save(new AdmissionMetric(result,"STUDENT_GRADE_50_CUT",new BigDecimal("1.74"),"등급"));
        metrics.save(new AdmissionMetric(result,"STUDENT_GRADE_70_CUT",new BigDecimal("1.75"),"등급"));
        mvc.perform(get("/api/v1/admissions/results").param("year","2026").param("q","중앙 경영학부"))
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").value(1.71))
                .andExpect(jsonPath("$.items[0].metrics[1].previousValue").value(1.80));
        var response=mvc.perform(get("/api/v1/admissions/results").param("year","2025")
                        .param("kind","college").param("q","가톨릭상지대 유아교육과 일반전형 수시1차"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].metrics[0].value").value(5.7))
                .andExpect(jsonPath("$.items[0].metrics[1].code").value("COLLEGE_STUDENT_MINIMUM"))
                .andExpect(jsonPath("$.items[0].metrics[1].value").value(8.1))
                .andReturn();
        long id = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(response.getResponse().getContentAsByteArray()).at("/items/0/recruitmentUnitId").asLong();
        mvc.perform(get("/api/v1/admissions/units/{id}",id).param("year","2025"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].universityId").value(7));
        var old=sources.save(new AdmissionSource(university,2025,"ADIGA","https://example.com/2025"));
        historical(old,fresh.getUnit(),"지역균형전형","1.84");
        mvc.perform(get("/api/v1/admissions/results").param("year","2025"))
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].metrics[0].value").value(1.84));
    }

    @Test void matchesArchiveSafelyAcrossSingleCampusOrphanUnitsAndJeongsiWhileBlockingAmbiguousCampuses() throws Exception {
        sources.deleteAll();
        schools.deleteAll();
        jdbc.update("""
            insert into universities (university_id,name,university_type,is_active,created_at,updated_at)
            values (3,'가천대학교','대학',true,now(),now()),
                   (2,'가야대학교','대학',true,now(),now()),
                   (14,'강원대학교','대학',true,now(),now()),
                   (165,'서영대학교','전문대학',true,now(),now())
            """);

        // 1. 가천대: 2025 has campus='글로벌' & selection='논술 전형'; 2026 has orphan duplicate unit with 0-metric ADIGA row + '논술'
        var gachon = schools.findById(3L).orElseThrow();
        var gachonAdiga = sources.save(new AdmissionSource(gachon, 2026, "ADIGA", "https://www.adiga.kr/"));
        var gachonSrc = sources.save(new AdmissionSource(gachon, 2026, "UNIVERSITY", "https://admission.gachon.ac.kr/"));
        var foodOrphan = units.save(new RecruitmentUnit(gachon, "식품영양학과", "", true));
        results.save(new AdmissionResult(gachonAdiga, gachon, foodOrphan, 2026, "SUSI", "논술", "논술")); // zero-metric shell row
        var foodUnit = units.save(new RecruitmentUnit(gachon, "식품영양학과", "", true));
        var gachonEssay = results.save(new AdmissionResult(gachonSrc, gachon, foodUnit, 2026, "SUSI", "논술", "논술"));
        metrics.save(new AdmissionMetric(gachonEssay, "STUDENT_GRADE_50_CUT", new BigDecimal("4.16"), "등급"));
        metrics.save(new AdmissionMetric(gachonEssay, "STUDENT_GRADE_70_CUT", new BigDecimal("4.26"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/3").param("year", "2026").param("q", "식품영양"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].metrics[0].code").value("STUDENT_GRADE_50_CUT"))
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").doesNotExist())
                .andExpect(jsonPath("$.items[0].metrics[1].code").value("STUDENT_GRADE_70_CUT"))
                .andExpect(jsonPath("$.items[0].metrics[1].previousValue").value(4.88));

        // 2. 가야대: 수시 일반전형 <-> 일반학생전형, 정시 (일반전형, '') <-> ('', '다군')
        var kaya = schools.findById(2L).orElseThrow();
        var kayaSrc = sources.save(new AdmissionSource(kaya, 2026, "UNIVERSITY", "https://ipsi.kaya.ac.kr/"));
        var nurseUnit = units.save(new RecruitmentUnit(kaya, "간호학과", "", true));
        var kayaSusi = results.save(new AdmissionResult(kayaSrc, kaya, nurseUnit, 2026, "SUSI", "학생부교과", "일반전형"));
        metrics.save(new AdmissionMetric(kayaSusi, "STUDENT_GRADE_50_CUT", new BigDecimal("2.75"), "등급"));
        metrics.save(new AdmissionMetric(kayaSusi, "STUDENT_GRADE_70_CUT", new BigDecimal("3.13"), "등급"));
        var kayaJeongsi = results.save(new AdmissionResult(kayaSrc, kaya, nurseUnit, 2026, "JEONGSI", "수능", "일반전형"));
        metrics.save(new AdmissionMetric(kayaJeongsi, "CSAT_KOREAN_PERCENTILE_70_CUT", new BigDecimal("46.0"), "백분위"));
        metrics.save(new AdmissionMetric(kayaJeongsi, "CSAT_PERCENTILE_MEAN_70_CUT", new BigDecimal("49.0"), "백분위"));

        mvc.perform(get("/api/v1/admissions/universities/2").param("year", "2026").param("phase", "SUSI"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").value(2.75))
                .andExpect(jsonPath("$.items[0].metrics[1].previousValue").value(3.5));

        mvc.perform(get("/api/v1/admissions/universities/2").param("year", "2026").param("phase", "JEONGSI"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].code").value("CSAT_KOREAN_PERCENTILE_70_CUT"))
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").value(37))
                .andExpect(jsonPath("$.items[0].metrics[1].code").value("CSAT_PERCENTILE_MEAN_70_CUT"))
                .andExpect(jsonPath("$.items[0].metrics[1].previousValue").doesNotExist());

        // 3. 강원대(혼합 캠퍼스): 삼척 캠퍼스 전용 2025 행은 무표기 2026 행과 절대 매칭 금지
        var kangwon = schools.findById(14L).orElseThrow();
        var kwSrc = sources.save(new AdmissionSource(kangwon, 2026, "UNIVERSITY", "https://admission.kangwon.ac.kr/"));
        var kwGlass = units.save(new RecruitmentUnit(kangwon, "안경광학과", "", true));
        var kwSusi = results.save(new AdmissionResult(kwSrc, kangwon, kwGlass, 2026, "SUSI", "학생부교과", "일반전형"));
        metrics.save(new AdmissionMetric(kwSusi, "STUDENT_GRADE_50_CUT", new BigDecimal("5.30"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/14").param("year", "2026").param("q", "안경광학과"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").doesNotExist());

        // 4. 서영대 간호학과(광주·파주 양쪽 캠퍼스 존재): 캠퍼스 미표기는 차단, 파주캠퍼스 명시 시 파주(2.0)만 매칭
        var seoyoung = schools.findById(165L).orElseThrow();
        var sySrc = sources.save(new AdmissionSource(seoyoung, 2026, "PROCOLLEGE", "https://www.procollege.kr/"));
        var syNurse = units.save(new RecruitmentUnit(seoyoung, "간호학과", "", true));
        var syRow = results.save(new AdmissionResult(sySrc, seoyoung, syNurse, 2026, "SUSI", "특별전형", "특성화고"));
        jdbc.update("update admission_results set recruitment_group='수시1차 · 주간' where result_id=?", syRow.getId());
        metrics.save(new AdmissionMetric(syRow, "COLLEGE_STUDENT_AVERAGE", new BigDecimal("3.80"), "등급"));
        var syPaju = results.save(new AdmissionResult(sySrc, seoyoung, syNurse, 2026, "SUSI", "특별전형", "특성화고"));
        jdbc.update("update admission_results set recruitment_group='수시1차 · 주간 · 파주캠퍼스' where result_id=?", syPaju.getId());
        metrics.save(new AdmissionMetric(syPaju, "COLLEGE_STUDENT_AVERAGE", new BigDecimal("2.30"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/165").param("year", "2026").param("q", "간호학과"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").doesNotExist())
                .andExpect(jsonPath("$.items[1].metrics[0].previousValue").value(2));

        // 5. 두 활성 모집단위 모두 2026 결과가 존재하면 중복 단위이므로 매칭 차단
        var foodUnit2 = units.save(new RecruitmentUnit(gachon, "식품영양학과", "", true));
        var gachonEssay2 = results.save(new AdmissionResult(gachonSrc, gachon, foodUnit2, 2026, "SUSI", "논술", "논술"));
        metrics.save(new AdmissionMetric(gachonEssay2, "STUDENT_GRADE_70_CUT", new BigDecimal("4.30"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/3").param("year", "2026").param("q", "식품영양"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[*].previousValue").isEmpty())
                .andExpect(jsonPath("$.items[1].metrics[*].previousValue").isEmpty());
    }

    @Test void matchesV3DepartmentTrackCampusAndMetricAliasesEndToEnd() throws Exception {
        sources.deleteAll();
        schools.deleteAll();
        jdbc.update("""
            insert into universities (university_id,name,university_type,is_active,created_at,updated_at)
            values (41,'경희대학교','대학',true,now(),now()),
                   (121,'동양미래대학교','전문대학',true,now(),now()),
                   (165,'서영대학교','전문대학',true,now(),now()),
                   (304,'충남대학교','대학',true,now(),now())
            """);

        // 1. 경희대: 기계공학부(stem <-> 기계공학과) + 정시 '수능[정시(나군-수능위주전형)'
        var khu = schools.findById(41L).orElseThrow();
        var khuSrc = sources.save(new AdmissionSource(khu, 2026, "ADIGA", "https://www.adiga.kr/"));
        var mech = units.save(new RecruitmentUnit(khu, "기계공학부", "", true));
        var khuJ = results.save(new AdmissionResult(khuSrc, khu, mech, 2026, "JEONGSI", "수능", "수능[정시(나군-수능위주전형)"));
        metrics.save(new AdmissionMetric(khuJ, "CSAT_KOREAN_PERCENTILE_70_CUT", new BigDecimal("88.0"), "백분위"));

        mvc.perform(get("/api/v1/admissions/universities/41").param("year", "2026").param("phase", "JEONGSI"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").value(85));

        // 2. 동양미래대: 컴퓨터소프트웨어공학과(3) + 정시 FINAL_SCHOOL / FINAL_TOP2_PERCENTILE
        var dmu = schools.findById(121L).orElseThrow();
        var dmuSrc = sources.save(new AdmissionSource(dmu, 2026, "UNIVERSITY", "https://www.dongyang.ac.kr/"));
        var dmuCs = units.save(new RecruitmentUnit(dmu, "컴퓨터소프트웨어공학과(3)", "", true));
        var dmuJ = results.save(new AdmissionResult(dmuSrc, dmu, dmuCs, 2026, "JEONGSI", "수능", "일반전형"));
        jdbc.update("update admission_results set recruitment_group='정시 주간' where result_id=?", dmuJ.getId());
        metrics.save(new AdmissionMetric(dmuJ, "FINAL_SCHOOL", new BigDecimal("4.20"), "등급"));
        metrics.save(new AdmissionMetric(dmuJ, "FINAL_TOP2_PERCENTILE", new BigDecimal("76.0"), "백분위"));

        mvc.perform(get("/api/v1/admissions/universities/121").param("year", "2026").param("phase", "JEONGSI"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[?(@.code=='FINAL_SCHOOL')].previousValue").value(org.hamcrest.Matchers.contains(3.6)))
                .andExpect(jsonPath("$.items[0].metrics[?(@.code=='FINAL_TOP2_PERCENTILE')].previousValue").value(org.hamcrest.Matchers.contains(65.5)));

        // 3. 충남대: 학생부종합Ⅰ[서류 <-> 학생부종합전형Ⅰ(서류전형)
        var cnu = schools.findById(304L).orElseThrow();
        var cnuSrc = sources.save(new AdmissionSource(cnu, 2026, "ADIGA", "https://www.adiga.kr/"));
        var cnuCs = units.save(new RecruitmentUnit(cnu, "컴퓨터융합학부", "", true));
        var cnuS = results.save(new AdmissionResult(cnuSrc, cnu, cnuCs, 2026, "SUSI", "학생부종합", "학생부종합Ⅰ[서류"));
        metrics.save(new AdmissionMetric(cnuS, "STUDENT_GRADE_70_CUT", new BigDecimal("2.90"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/304").param("year", "2026").param("q", "컴퓨터융합"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").isNumber());

        // 4. 서영대: 단일 캠퍼스(광주) 물리치료과 — 광주캠퍼스는 매칭, 파주캠퍼스는 차단
        var sy = schools.findById(165L).orElseThrow();
        var sySrc = sources.save(new AdmissionSource(sy, 2026, "PROCOLLEGE", "https://www.procollege.kr/"));
        var syPt = units.save(new RecruitmentUnit(sy, "물리치료과", "", true));
        var syOk = results.save(new AdmissionResult(sySrc, sy, syPt, 2026, "SUSI", "특별전형", "일반고"));
        jdbc.update("update admission_results set recruitment_group='수시1차 · 주간 · 광주캠퍼스' where result_id=?", syOk.getId());
        metrics.save(new AdmissionMetric(syOk, "COLLEGE_STUDENT_AVERAGE", new BigDecimal("4.10"), "등급"));
        var syWrong = results.save(new AdmissionResult(sySrc, sy, syPt, 2026, "SUSI", "특별전형", "일반고"));
        jdbc.update("update admission_results set recruitment_group='수시1차 · 주간 · 파주캠퍼스' where result_id=?", syWrong.getId());
        metrics.save(new AdmissionMetric(syWrong, "COLLEGE_STUDENT_AVERAGE", new BigDecimal("4.10"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/165").param("year", "2026").param("q", "물리치료"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").isNumber())
                .andExpect(jsonPath("$.items[1].metrics[0].previousValue").doesNotExist());
    }

    @Test void matchesV4LooseTrackSchoolRenameAndMultiSubmajorEndToEnd() throws Exception {
        sources.deleteAll();
        schools.deleteAll();
        jdbc.update("""
            insert into universities (university_id,name,university_type,is_active,created_at,updated_at)
            values (14,'강원대학교','대학',true,now(),now()),
                   (31,'경북대학교','대학',true,now(),now()),
                   (47,'고려대학교','대학',true,now(),now()),
                   (64,'국립경국대학교','대학',true,now(),now()),
                   (207,'순천향대학교','대학',true,now(),now())
            """);

        // 1. 강원대: 일반교과전형 <-> 일반전형 (verified rename), 도시건축학과(5년제)는 차단
        var kw = schools.findById(14L).orElseThrow();
        var kwSrc = sources.save(new AdmissionSource(kw, 2026, "ADIGA", "https://www.adiga.kr/"));
        var kwKor = units.save(new RecruitmentUnit(kw, "국어교육과", "", true));
        var kwRow = results.save(new AdmissionResult(kwSrc, kw, kwKor, 2026, "SUSI", "학생부교과", "일반교과전형"));
        metrics.save(new AdmissionMetric(kwRow, "STUDENT_GRADE_70_CUT", new BigDecimal("2.80"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/14").param("year", "2026").param("q", "국어교육과"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").isNumber());

        // 2. 국립경국대: 바른인재 <-> NUG 인재전형
        var gknu = schools.findById(64L).orElseThrow();
        var gknuSrc = sources.save(new AdmissionSource(gknu, 2026, "ADIGA", "https://www.adiga.kr/"));
        var gknuNurse = units.save(new RecruitmentUnit(gknu, "간호학과", "", true));
        var gknuRow = results.save(new AdmissionResult(gknuSrc, gknu, gknuNurse, 2026, "SUSI", "학생부종합", "학생부종합[바른인재전형"));
        metrics.save(new AdmissionMetric(gknuRow, "STUDENT_GRADE_70_CUT", new BigDecimal("3.30"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/64").param("year", "2026").param("q", "간호학과"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").isNumber());

        // 3. 고려대: 반도체공학과 정시 계약학과 <-> 일반(가군)
        var ku = schools.findById(47L).orElseThrow();
        var kuSrc = sources.save(new AdmissionSource(ku, 2026, "ADIGA", "https://www.adiga.kr/"));
        var kuSemi = units.save(new RecruitmentUnit(ku, "반도체공학과", "", true));
        var kuRow = results.save(new AdmissionResult(kuSrc, ku, kuSemi, 2026, "JEONGSI", "수능", "수능:일반전형(계약학과)"));
        metrics.save(new AdmissionMetric(kuRow, "CSAT_PERCENTILE_MEAN_70_CUT", new BigDecimal("97.0"), "백분위"));

        mvc.perform(get("/api/v1/admissions/universities/47").param("year", "2026").param("phase", "JEONGSI"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").value(93.33));

        // 4. 경북대: 사회복지학부(사회복지미시전공, 사회복지거시전공) <-> 사회복지학부 (multi-submajor parent)
        var knu = schools.findById(31L).orElseThrow();
        var knuSrc = sources.save(new AdmissionSource(knu, 2026, "ADIGA", "https://www.adiga.kr/"));
        var knuSw = units.save(new RecruitmentUnit(knu, "사회복지학부(사회복지미시전공, 사회복지거시전공)", "", true));
        var knuRow = results.save(new AdmissionResult(knuSrc, knu, knuSw, 2026, "SUSI", "학생부교과", "교과우수자전형"));
        metrics.save(new AdmissionMetric(knuRow, "STUDENT_GRADE_70_CUT", new BigDecimal("3.10"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/31").param("year", "2026").param("q", "사회복지학부"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").isNumber());

        // 5. 순천향대: 충청형지역인재전형(2025 지역인재 분할 전형) 반드시 차단
        var sch = schools.findById(207L).orElseThrow();
        var schSrc = sources.save(new AdmissionSource(sch, 2026, "ADIGA", "https://www.adiga.kr/"));
        var schNurse = units.save(new RecruitmentUnit(sch, "간호학과", "", true));
        var schRow = results.save(new AdmissionResult(schSrc, sch, schNurse, 2026, "SUSI", "학생부교과", "충청형지역인재전형"));
        metrics.save(new AdmissionMetric(schRow, "STUDENT_GRADE_70_CUT", new BigDecimal("2.50"), "등급"));

        mvc.perform(get("/api/v1/admissions/universities/207").param("year", "2026").param("q", "간호학과"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics[0].previousValue").doesNotExist());
    }
}
