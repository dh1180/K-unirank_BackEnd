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
import org.springframework.test.util.ReflectionTestUtils;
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
class GradeComparisonApiIntegrationTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired UniversityRepository schools;
    @Autowired RecruitmentUnitRepository units;
    @Autowired AdmissionSourceRepository sources;
    @Autowired AdmissionResultRepository results;
    @Autowired AdmissionMetricRepository metrics;

    private University school;
    private AdmissionSource adiga;
    private AdmissionSource universitySource;

    @BeforeEach
    void setUp() {
        metrics.deleteAll();
        results.deleteAll();
        sources.deleteAll();
        units.deleteAll();
        schools.deleteAll();
        school = schools.save(new University("새빛대학교", "서울", true));
        adiga = sources.save(new AdmissionSource(school, 2026, "ADIGA", "https://example.org/adiga"));
        universitySource = sources.save(new AdmissionSource(
                school, 2026, "UNIVERSITY", "https://example.org/official"));
    }

    private RecruitmentUnit unit(String name) {
        return units.save(new RecruitmentUnit(school, name, "", true));
    }

    private AdmissionResult add(RecruitmentUnit unit, AdmissionSource source, String track,
                                String selection, String cut50, String cut70) {
        AdmissionResult result = results.save(new AdmissionResult(
                source, school, unit, 2026, "SUSI", track, selection
        ));
        if (cut50 != null)
            metrics.save(new AdmissionMetric(result, "STUDENT_GRADE_50_CUT", new BigDecimal(cut50), "등급"));
        if (cut70 != null)
            metrics.save(new AdmissionMetric(result, "STUDENT_GRADE_70_CUT", new BigDecimal(cut70), "등급"));
        return result;
    }

    @Test
    void prefers70CutAndCalculatesChartWithOnlyComparable70Samples() throws Exception {
        add(unit("컴퓨터공학과"), adiga, "학생부교과", "일반", "2.0", "2.6");
        add(unit("산업공학과"), adiga, "학생부교과", "일반", "2.3", "2.8");
        add(unit("화학공학과"), adiga, "학생부교과", "일반", "2.1", null);
        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "2.7").param("scope", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedYear").value(2026))
                .andExpect(jsonPath("$.totalCount").value(3))
                .andExpect(jsonPath("$.chartMin").value(2))
                .andExpect(jsonPath("$.chartUniversityCount").value(1))
                .andExpect(jsonPath("$.charts[0].sampleCount").value(2))
                .andExpect(jsonPath("$.charts[0].averageCut").value(2.70))
                .andExpect(jsonPath("$.charts[0].referenceBasis").value("70% 컷"));
    }

    @Test
    void comparisonUsesCountsFromTheSameResultAsTheDisplayedCut() throws Exception {
        RecruitmentUnit unit = unit("컴퓨터공학과");
        add(unit, adiga, "학생부교과", "일반전형", "2.2", "2.7");
        AdmissionResult official = add(unit, universitySource, "학생부교과", "일반전형", "2.1", "2.6");
        ReflectionTestUtils.setField(official, "recruitmentCount", 24);
        ReflectionTestUtils.setField(official, "competitionRate", new BigDecimal("6.750"));
        results.save(official);
        add(unit("영어영문학과"), adiga, "학생부교과", "교과", "3.0", null);

        mvc.perform(get("/api/v1/admissions/compare").param("grade", "2.6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.items[0].resultId").value(official.getId().intValue()))
                .andExpect(jsonPath("$.items[0].referenceCut").value(2.6))
                .andExpect(jsonPath("$.items[0].recruitmentCount").value(24))
                .andExpect(jsonPath("$.items[0].competitionRate").value(6.75))
                .andExpect(jsonPath("$.items[1].recruitmentCount").doesNotExist())
                .andExpect(jsonPath("$.items[1].competitionRate").doesNotExist());
    }

    @Test
    void choosesUniversitySourceBeforeNearbyFiltering() throws Exception {
        RecruitmentUnit unit = unit("소프트웨어학부");
        add(unit, adiga, "학생부교과", "일반전형", "2.2", "2.7");
        add(unit, universitySource, "학생부교과", "일반전형", "4.0", "4.1");

        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "2.7").param("chart_min", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));

        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "2.7").param("scope", "all").param("chart_min", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].sourceType").value("UNIVERSITY"))
                .andExpect(jsonPath("$.items[0].referenceCut").value(4.1));
    }

    @Test
    void removesRestrictedAdmissionTracksUnlessSpecialAll() throws Exception {
        add(unit("경영학과"), adiga, "학생부교과", "일반", "3.0", "3.1");
        add(unit("통계학과"), adiga, "학생부교과", "기회균등할당제", "3.0", "3.1");
        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "3.1").param("scope", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1));

        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "3.1").param("scope", "all").param("special", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2));
    }

    @Test
    void filtersBeforePaginationAndChartingAndRestoresSpecialSelectionsOnRequest() throws Exception {
        add(unit("특수교육과"), adiga, "학생부교과", "일반전형", "3.0", "3.1");
        add(unit("지역건설공학과"), adiga, "학생부교과", "교과우수자전형", "3.1", "3.3");
        add(unit("경영학부"), adiga, "학생부교과", "특성과고교졸업자전형", "2.9", "3.0");
        add(unit("공학부"), universitySource, "학생부교과", "특성화교과전형", "2.5", "2.8");
        add(unit("간호학과"), adiga, "학생부교과", "특성화 고교(졸업자)", "2.5", "2.8");
        add(unit("국문학과"), adiga, "학생부교과", "농ㆍ어촌학생", "2.8", "2.9");

        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1")
                        .param("size", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.special").value("exclude"))
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.items[0].selectionName").value("교과우수자전형"))
                .andExpect(jsonPath("$.charts[0].sampleCount").value(2))
                .andExpect(jsonPath("$.charts[0].averageCut").value(3.2));

        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1")
                        .param("special", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.special").value("all"))
                .andExpect(jsonPath("$.totalCount").value(6))
                .andExpect(jsonPath("$.charts[0].sampleCount").value(6));
    }

    @Test
    void keepsSelfNominationAndFiltersOtherEligibilityRequirementsInHolisticTrack() throws Exception {
        RecruitmentUnit department = unit("영어영문학과");
        for (String name : new String[] {"학생부종합(KU자기추천)", "학교장 추천", "지역·균형",
                "사회적 배려자", "정원 외", "마이스터고", "재직자", "한림케어전형2"}) {
            add(department, adiga, "학생부종합", name, "3.0", "3.1");
        }

        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1")
                        .param("track", "holistic").param("special", "exclude"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].selectionName").value("학생부종합(KU자기추천)"));
    }

    @Test
    void excludesExactDoubleOneButProtectsMedicineAndOneSidedCut() throws Exception {
        add(unit("일반학과"), adiga, "학생부교과", "일반", "1", "1.00");
        add(unit("의예과"), adiga, "학생부교과", "일반", "1", "1");
        add(unit("보호학과"), adiga, "학생부교과", "일반", "1", "1.5");
        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "1.0").param("scope", "all").param("chart_min", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2));
        org.junit.jupiter.api.Assertions.assertEquals(3, results.count());
    }

    @Test
    void supportsTrackAndRegionAndChartOnlySampleMinimum() throws Exception {
        add(unit("전자공학과"), adiga, "학생부종합", "일반", "3.4", "3.6");
        add(unit("전자소프트웨어학부"), adiga, "학생부종합", "일반", "3.2", null);
        add(unit("기계공학과"), adiga, "학생부교과", "일반", "3.0", "3.0");

        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "3.5").param("track", "holistic")
                        .param("region", "서울").param("q", "전자")
                        .param("scope", "all").param("chart_min", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.charts[0].sampleCount").value(1))
                .andExpect(jsonPath("$.charts[0].referenceBasis").value("70% 컷"));

        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "3.5").param("track", "holistic")
                        .param("scope", "all").param("chart_min", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.chartUniversityCount").value(0));
    }

    @Test
    void preservesMultiRegionAndExactUniversityConstraints() throws Exception {
        add(unit("컴퓨터공학과"), adiga, "학생부교과", "일반", "3.0", "3.1");
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1")
                        .param("region", "경기,서울").param("university", "새빛대학교"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(1));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1")
                        .param("university", "건국대학교,동국대학교,홍익대학교,새빛대학교"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(1));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1")
                        .param("region", "경기,인천"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(0));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1")
                        .param("university", "다른대학교"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(0));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "3.1").param("region", "잘못된지역"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void exactUniversityFetchKeepsBothSourcesAndNormalizesSpacingBeforePagination() throws Exception {
        RecruitmentUnit unit = unit("인공 지능학과");
        add(unit, adiga, "학생부교과", "일반", "2.2", "2.7");
        add(unit, universitySource, "학생부교과", "일반", "2.5", "2.8");
        school = schools.save(new University("새빛대학교 제2캠퍼스", "경기", true));
        var other = sources.save(new AdmissionSource(school, 2026, "UNIVERSITY", "https://example.org/other"));
        add(unit("인공지능학과"), other, "학생부교과", "일반", "2.2", "2.7");

        mvc.perform(get("/api/v1/admissions/compare").param("grade", "2.7")
                        .param("q", "인공지능").param("university", "새빛 대학교"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].sourceType").value("UNIVERSITY"))
                .andExpect(jsonPath("$.items[0].referenceCut").value(2.8));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "2.7")
                        .param("q", "인공 지능").param("university", "새빛대학교,새빛대학교제2캠퍼스"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2));
    }

    @Test
    void provinceDoesNotMatchAnotherCityOrStreetAndHandlesCombinedRegion() throws Exception {
        ReflectionTestUtils.setField(school, "region", "경기도");
        ReflectionTestUtils.setField(school, "address", "경기도 광주시 서울로 1");
        schools.save(school);
        add(unit("국어교육과"), adiga, "학생부교과", "일반", "2.0", "2.3");
        school = schools.save(new University("빛고을대학교", "전남광주특별광역시", true));
        ReflectionTestUtils.setField(school, "address", "[12345] 전남광주특별광역시 북구 대학로 1");
        schools.save(school);
        var city = sources.save(new AdmissionSource(school, 2026, "UNIVERSITY", "https://example.org/city"));
        add(unit("국어교육과"), city, "학생부교과", "일반", "2.0", "2.3");
        school = schools.save(new University("남도대학교", "전남광주특별광역시", true));
        ReflectionTestUtils.setField(school, "address", "전남광주특별광역시 나주시 대학로 1");
        schools.save(school);
        var county = sources.save(new AdmissionSource(school, 2026, "UNIVERSITY", "https://example.org/county"));
        add(unit("국어교육과"), county, "학생부교과", "일반", "2.0", "2.3");

        mvc.perform(get("/api/v1/admissions/compare").param("grade", "2.3").param("region", "광주"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].universityName").value("빛고을대학교"));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "2.3").param("region", "전남"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].universityName").value("남도대학교"));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "2.3").param("region", "서울"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void medicineDoesNotIncludeOtherProfessionsOrSportsMedicine() throws Exception {
        for (String name : new String[] {"의예과", "의과대학 의학과", "의학부", "수의예과", "치의예과",
                "한의예과", "한의학과", "스포츠의학과"}) {
            add(unit(name), adiga, "학생부교과", "일반", "1.2", "1.4");
        }
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "1.4").param("q", "의예,의학과,의학부"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(3));
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "1.4").param("q", "수의예,수의학"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].recruitmentUnitName").value("수의예과"));
    }

    @Test
    void validatesGradeAndPagination() throws Exception {
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "9.2"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admissions/compare").param("grade", "nan"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admissions/compare")
                        .param("grade", "3").param("size", "101"))
                .andExpect(status().isBadRequest());
    }
}
