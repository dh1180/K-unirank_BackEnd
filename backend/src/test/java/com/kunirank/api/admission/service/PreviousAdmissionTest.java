package com.kunirank.api.admission.service;

import com.kunirank.api.admission.dto.AdmissionMetricResponse;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PreviousAdmissionTest {

    @Test
    void normalizesFourYearSusiSelectionNamesWithoutConflatingDistinctTracks() {
        // 가천대 논술 / 학생부우수자 / 실기
        assertEquals(
                PreviousAdmission.normalize("SUSI", "논술", "논술", "", false),
                PreviousAdmission.normalize("SUSI", "논술", "논술 전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "실기", "실기우수자", "", false),
                PreviousAdmission.normalize("SUSI", "실기/실적", "실기우수자 전형", "", false)
        );
        // 가야대 지역인재 / 정원외_농어촌학생 / 기초생활수급자전형전형
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과(지역인재)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "지역인재전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과(정원외_농어촌학생)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "농어촌학생전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과(정원외_기초생활수급자)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "기초생활수급자전형전형", "", false)
        );
        // 서울대 수시모집 일반·지역균형·기회균형_사회통합
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "수시모집 일반전형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "수시 일반전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "수시모집 기회균형특별전형_사회통합", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "수시 기회균형특별전형(사회통합)", "", false)
        );
        // 동국대 WISE, 경국대, 상지대, 백석대, 한성대, 로마숫자
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부위주(교과)-교과전형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "교과전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과[지역인재전형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "지역인재전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과(수시-교과일반)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "교과일반전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과(지역인재)(일반)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "지역인재(일반)", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과(교과우수-수능 최저학력기준 적용)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "교과우수전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합Ⅱ전형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합II전형", "", false)
        );

        // MUST NOT conflate 교과 vs 종합 or distinct sub-tracks!
        assertNotEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "일반전형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "일반전형", "", false)
        );
        assertNotEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "인하미래인재(면접형)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "인하미래인재", "", false)
        );
        assertNotEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "인하미래인재(면접형)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "인하미래인재(서류형)", "", false)
        );
    }

    @Test
    void normalizesFourYearJeongsiGroupsAndGenericTracksStrictly() {
        // 성균관대 / 한양대 / 동국대 / 고려대 / 연세대
        var skku26 = PreviousAdmission.normalize("JEONGSI", "수능", "일반전형 가군", "", false);
        var skku25 = PreviousAdmission.normalize("JEONGSI", "수능", "일반", "가군", false);
        assertEquals(skku26, skku25);
        assertEquals("가군", skku26.group());
        assertTrue(skku26.jeongsiGeneric());

        var hyu26 = PreviousAdmission.normalize("JEONGSI", "수능", "수능(가군 일반)", "", false);
        assertEquals(skku25, hyu26);

        var dgu26 = PreviousAdmission.normalize("JEONGSI", "수능", "수능(나군(일반))", "", false);
        var dgu25 = PreviousAdmission.normalize("JEONGSI", "수능", "일반", "나군", false);
        assertEquals(dgu26, dgu25);

        var ysu26 = PreviousAdmission.normalize("JEONGSI", "수능", "일반전형[일반계열]", "", false);
        var ysu25 = PreviousAdmission.normalize("JEONGSI", "수능", "", "가군일반전형", false);
        assertTrue(ysu26.jeongsiGeneric());
        assertTrue(ysu25.jeongsiGeneric());
        assertEquals("가군", ysu25.group());
        assertEquals("일반", ysu25.name());

        var ysuRural26 = PreviousAdmission.normalize("JEONGSI", "수능", "고른기회전형[농어촌학생]", "", false);
        var ysuRural25 = PreviousAdmission.normalize("JEONGSI", "수능", "", "가군농어촌학생", false);
        assertEquals("농어촌학생", ysuRural26.name());
        assertEquals("농어촌학생", ysuRural25.name());
        assertEquals("가군", ysuRural25.group());
        assertFalse(ysuRural25.jeongsiGeneric());

        // Different recruitment groups must never be compatible
        assertFalse(PreviousAdmission.groupsCompatible("가군", "나군"));
        assertTrue(PreviousAdmission.groupsCompatible("", "다군"));
        assertTrue(PreviousAdmission.groupsCompatible("가군", "가군"));
    }

    @Test
    void normalizesCollegeRoundsDayNightAndCategoriesSafely() {
        // 오산대 / 강동대 / 국제예술대 일반전형
        assertEquals(
                PreviousAdmission.normalize("SUSI", "", "정원 내 일반전형", "수시1차", true),
                PreviousAdmission.normalize("SUSI", "일반전형", "", "수시1차 · 주간", true)
        );
        assertEquals(
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시모집 · 주간", true),
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시", true)
        );
        assertEquals(
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시모집 · 야간", true),
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시 · 야간", true)
        );

        // MUST NEVER mix 수시1차 vs 수시2차 or 주간 vs 야간!
        assertNotEquals(
                PreviousAdmission.normalize("SUSI", "일반전형", "", "수시1차 · 주간", true),
                PreviousAdmission.normalize("SUSI", "일반전형", "", "수시2차 · 주간", true)
        );
        assertNotEquals(
                PreviousAdmission.normalize("SUSI", "일반전형", "", "수시1차 · 주간", true),
                PreviousAdmission.normalize("SUSI", "일반전형", "", "수시1차 · 야간", true)
        );
        assertNotEquals(
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시모집 · 주간", true),
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시 · 야간", true)
        );
    }

    @Test
    void comparesExactAndEquivalentGuideMetricsWithoutMixingDefinitions() {
        var cur = List.of(
                new AdmissionMetricResponse("GUIDE_AVERAGE", "등급", new BigDecimal("4.20")),
                new AdmissionMetricResponse("GUIDE_LOW", "등급", new BigDecimal("5.80")),
                new AdmissionMetricResponse("STUDENT_GRADE_70_CUT", "등급", new BigDecimal("2.50")),
                new AdmissionMetricResponse("COLLEGE_STUDENT_AVERAGE", "등급", new BigDecimal("3.40")),
                new AdmissionMetricResponse("CSAT_CONVERTED_SCORE_70_CUT", "점", new BigDecimal("610.0"))
        );
        var prior = List.of(
                new AdmissionMetricResponse("COLLEGE_STUDENT_GUIDE_AVERAGE", "등급", new BigDecimal("4.50")),
                new AdmissionMetricResponse("COLLEGE_STUDENT_GUIDE_MINIMUM", "등급", new BigDecimal("6.10")),
                new AdmissionMetricResponse("STUDENT_GRADE_AVG", "등급", new BigDecimal("2.30")),
                new AdmissionMetricResponse("CSAT_CONVERTED_SCORE_70_CUT", "점", new BigDecimal("605.0"))
        );

        var out = PreviousAdmission.compare(cur, prior);
        assertEquals(new BigDecimal("4.50"), out.get(0).previousValue()); // GUIDE_AVERAGE <-> COLLEGE_STUDENT_GUIDE_AVERAGE
        assertEquals(new BigDecimal("6.10"), out.get(1).previousValue()); // GUIDE_LOW <-> COLLEGE_STUDENT_GUIDE_MINIMUM
        assertNull(out.get(2).previousValue()); // STUDENT_GRADE_70_CUT MUST NOT match STUDENT_GRADE_AVG
        assertNull(out.get(3).previousValue()); // COLLEGE_STUDENT_AVERAGE MUST NOT match COLLEGE_STUDENT_GUIDE_AVERAGE
        assertNull(out.get(4).previousValue()); // CONVERTED_SCORE MUST NOT compare
    }

    @Test
    void normalizesMiddleDotsAndLooseDepartmentNames() {
        assertEquals(
                PreviousAdmission.normDept("전기ㆍ전자ㆍ통신공학부"),
                PreviousAdmission.normDept("전기·전자·통신공학부")
        );
        assertEquals(
                PreviousAdmission.looseDept("컴퓨터학부 인공지능컴퓨팅전공"),
                PreviousAdmission.looseDept("컴퓨터학부(인공지능컴퓨팅전공)")
        );
        assertEquals(
                PreviousAdmission.looseDept("우주항공시스템공학부(우주항공공학전공)"),
                PreviousAdmission.looseDept("우주항공시스템공학부-우주항공공학전공")
        );
    }
}
