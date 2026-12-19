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
}
