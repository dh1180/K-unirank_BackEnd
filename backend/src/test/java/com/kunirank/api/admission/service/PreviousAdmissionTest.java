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

        // V3: 단국대 죽전/천안, 충남대, 한서대, 용인대, 백석대, 전북대
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과(지역균형선발)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과전형 - 지역균형선발", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합(DKU인재-면접형)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합전형 - DKU 인재(면접형)", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합(교육기회배려자)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합전형 – 교육기회배려자(정원외)", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합Ⅰ[서류", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합전형Ⅰ(서류전형)", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합Ⅰ[일반(300)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합전형Ⅰ(일반전형)", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과전형1", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부교과 1 전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "학생부위주(교과)[일반학생 전형(학생부 100%)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "일반학생전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합(창의인재)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "창의인재(학생부종합전형 / 서류평가 100%)", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "농어촌학생전형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "농어촌학생(종합)", "", false)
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
        assertNotEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "미래인재전형-서류형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "미래인재전형", "", false)
        );
        // 덕성여대 수능100% / 학생부100% (no parens) must retain 100%
        assertEquals("학생부100%", PreviousAdmission.normalize("SUSI", "학생부교과", "학생부 100%전형", "", false).name());

        // V4: (정원외) prefix, [교과] bracket suffix, (계약학과)/-계약학과 suffix
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "기회균형선발전형", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "(정원외)기회균형선발전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부교과", "농어촌학생전형[교과]", "", false),
                PreviousAdmission.normalize("SUSI", "학생부교과", "농어촌학생전형", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합:학업우수전형(계약학과)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학업우수", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합(탐구형-계약학과)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합(탐구형)", "", false)
        );
        assertEquals(
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합(면접형-과학인재-계약학과)", "", false),
                PreviousAdmission.normalize("SUSI", "학생부종합", "학생부종합(면접형-과학인재)", "", false)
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

        // V3: 건국대, 경희대, 국립부경대, 아주대, 중원대, 협성대, 한라대, 한국전통문화대
        var ku26 = PreviousAdmission.normalize("JEONGSI", "수능", "수능(KU일반학생)-나군", "", false);
        assertEquals("KU일반학생", ku26.name());
        assertEquals("나군", ku26.group());
        assertTrue(ku26.jeongsiGeneric());

        var khu26 = PreviousAdmission.normalize("JEONGSI", "수능", "수능[정시(가군-수능위주전형)", "", false);
        assertEquals("수능위주", khu26.name());
        assertEquals("가군", khu26.group());
        assertTrue(khu26.jeongsiGeneric());

        var pknu26 = PreviousAdmission.normalize("JEONGSI", "수능", "수능(정시 가군)", "", false);
        assertEquals("수능", pknu26.name());
        assertEquals("가군", pknu26.group());
        assertTrue(pknu26.jeongsiGeneric());
        assertTrue(pknu26.comparableTrack(false));

        var ajou26 = PreviousAdmission.normalize("JEONGSI", "수능", "일반전형3", "", false);
        assertEquals("일반3", ajou26.name());
        assertTrue(ajou26.jeongsiGeneric());

        var hsu25 = PreviousAdmission.normalize("JEONGSI", "수능", "일반(수능)", "다군", false);
        assertEquals("일반", hsu25.name());
        assertTrue(hsu25.jeongsiGeneric());

        var nuch26 = PreviousAdmission.normalize("JEONGSI", "수능", "수능우수자", "정시", false);
        var nuch25 = PreviousAdmission.normalize("JEONGSI", "수능", "정시모집", "군외", false);
        assertEquals("", nuch26.group());
        assertEquals("", nuch25.group());
        assertTrue(nuch26.jeongsiGeneric());
        assertTrue(nuch25.jeongsiGeneric());

        // V4: 고려대 계약학과, 성균관대 계약학과/사범계열, 한신대 계열모집, 숙명여대 회귀 방지
        var kuContract = PreviousAdmission.normalize("JEONGSI", "수능", "수능:일반전형(계약학과)", "", false);
        assertEquals("일반", kuContract.name());
        assertTrue(kuContract.jeongsiGeneric());

        var skkuContract = PreviousAdmission.normalize("JEONGSI", "수능", "일반전형 가군-계약학과", "", false);
        assertEquals("일반", skkuContract.name());
        assertEquals("가군", skkuContract.group());
        assertTrue(skkuContract.jeongsiGeneric());

        var skkuEdu = PreviousAdmission.normalize("JEONGSI", "수능", "일반전형 나군-사범계열", "", false);
        assertEquals("일반(사범계열)", skkuEdu.name());
        assertEquals("나군", skkuEdu.group());
        assertTrue(skkuEdu.jeongsiGeneric());

        var hanshin25 = PreviousAdmission.normalize("JEONGSI", "수능", "일반학생(계열모집)", "가군", false);
        assertTrue(hanshin25.jeongsiGeneric());

        var sookmyung = PreviousAdmission.normalize("JEONGSI", "수능", "수능(일반학생(정시가군-인문계, 자연계)전형)", "", false);
        assertEquals("가군", sookmyung.group());
        assertTrue(sookmyung.jeongsiGeneric());

        // Different recruitment groups must never be compatible
        assertFalse(PreviousAdmission.groupsCompatible("가군", "나군"));
        assertTrue(PreviousAdmission.groupsCompatible("", "다군"));
        assertTrue(PreviousAdmission.groupsCompatible("가군", "가군"));
    }

    @Test
    void normalizesCollegeRoundsDayNightCampusAndCategoriesSafely() {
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
        // 울산과학대 정시 1차 <-> 정시모집 · 주간
        assertEquals(
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시모집 · 주간", true),
                PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시 1차", true)
        );
        // 대구공업대 특별전형(일반고 졸업자) <-> (특별전형, 일반고)
        assertEquals(
                PreviousAdmission.normalize("SUSI", "", "특별전형(일반고 졸업자)", "수시1차", true),
                PreviousAdmission.normalize("SUSI", "특별전형", "일반고", "수시1차 · 주간", true)
        );
        // 서영대 정시/수시 캠퍼스 & 야간 보존, 캠퍼스 확인 중 차단
        var syJeongsi = PreviousAdmission.normalize("JEONGSI", "일반전형", "", "정시모집 · 주간 · 파주캠퍼스", true);
        assertEquals("정시·파주캠퍼스", syJeongsi.group());
        assertArrayEquals(new String[]{"정시", "파주캠퍼스"}, PreviousAdmission.splitGroupCampus(syJeongsi.group()));
        assertTrue(PreviousAdmission.campusMatches("파주캠퍼스", "파주"));
        assertFalse(PreviousAdmission.campusMatches("파주캠퍼스", "광주"));

        var syNightPaju = PreviousAdmission.normalize("SUSI", "특별전형", "일반고", "수시1차 · 야간 · 파주캠퍼스", true);
        assertEquals("수시1차·야간·파주캠퍼스", syNightPaju.group());
        var syPending = PreviousAdmission.normalize("SUSI", "특별전형", "일반고", "수시1차 · 주간 · 캠퍼스 확인 중", true);
        assertTrue(syPending.group().contains("캠퍼스확인중"));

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
    void comparesExactAndEquivalentMetricsWithoutMixingDefinitions() {
        var cur = List.of(
                new AdmissionMetricResponse("GUIDE_AVERAGE", "등급", new BigDecimal("4.20")),
                new AdmissionMetricResponse("GUIDE_LOW", "등급", new BigDecimal("5.80")),
                new AdmissionMetricResponse("STUDENT_GRADE_70_CUT", "등급", new BigDecimal("2.50")),
                new AdmissionMetricResponse("COLLEGE_STUDENT_AVERAGE", "등급", new BigDecimal("3.40")),
                new AdmissionMetricResponse("CSAT_CONVERTED_SCORE_70_CUT", "점", new BigDecimal("610.0")),
                new AdmissionMetricResponse("FINAL_SCHOOL", "등급", new BigDecimal("5.20")),
                new AdmissionMetricResponse("FINAL_TOP2_GRADE", "등급", new BigDecimal("3.50")),
                new AdmissionMetricResponse("FINAL_TOP2_PERCENTILE", "백분위", new BigDecimal("75.50")),
                new AdmissionMetricResponse("INITIAL_SCHOOL_AVERAGE", "등급", new BigDecimal("2.28")),
                new AdmissionMetricResponse("INITIAL_CSAT_AVERAGE", "등급", new BigDecimal("2.25"))
        );
        var prior = List.of(
                new AdmissionMetricResponse("COLLEGE_STUDENT_GUIDE_AVERAGE", "등급", new BigDecimal("4.50")),
                new AdmissionMetricResponse("COLLEGE_STUDENT_GUIDE_MINIMUM", "등급", new BigDecimal("6.10")),
                new AdmissionMetricResponse("STUDENT_GRADE_AVG", "등급", new BigDecimal("2.30")),
                new AdmissionMetricResponse("CSAT_CONVERTED_SCORE_70_CUT", "점", new BigDecimal("605.0")),
                new AdmissionMetricResponse("COLLEGE_FINAL_SCHOOL_GRADE", "등급", new BigDecimal("4.00")),
                new AdmissionMetricResponse("COLLEGE_FINAL_TOP2_GRADE", "등급", new BigDecimal("4.00")),
                new AdmissionMetricResponse("COLLEGE_FINAL_TOP2_PERCENTILE", "백분위", new BigDecimal("68.00")),
                new AdmissionMetricResponse("INITIAL_GRADE_AVG", "등급", new BigDecimal("1.60")),
                new AdmissionMetricResponse("INITIAL_CSAT_GRADE_AVG", "등급", new BigDecimal("2.00"))
        );

        var out = PreviousAdmission.compare(cur, prior);
        assertEquals(new BigDecimal("4.50"), out.get(0).previousValue()); // GUIDE_AVERAGE <-> COLLEGE_STUDENT_GUIDE_AVERAGE
        assertEquals(new BigDecimal("6.10"), out.get(1).previousValue()); // GUIDE_LOW <-> COLLEGE_STUDENT_GUIDE_MINIMUM
        assertNull(out.get(2).previousValue()); // STUDENT_GRADE_70_CUT MUST NOT match STUDENT_GRADE_AVG
        assertNull(out.get(3).previousValue()); // COLLEGE_STUDENT_AVERAGE MUST NOT match COLLEGE_STUDENT_GUIDE_AVERAGE
        assertNull(out.get(4).previousValue()); // CONVERTED_SCORE MUST NOT compare
        assertEquals(new BigDecimal("4.00"), out.get(5).previousValue()); // FINAL_SCHOOL <-> COLLEGE_FINAL_SCHOOL_GRADE
        assertEquals(new BigDecimal("4.00"), out.get(6).previousValue()); // FINAL_TOP2_GRADE <-> COLLEGE_FINAL_TOP2_GRADE
        assertEquals(new BigDecimal("68.00"), out.get(7).previousValue()); // FINAL_TOP2_PERCENTILE <-> COLLEGE_FINAL_TOP2_PERCENTILE
        assertEquals(new BigDecimal("1.60"), out.get(8).previousValue()); // INITIAL_SCHOOL_AVERAGE <-> INITIAL_GRADE_AVG
        assertEquals(new BigDecimal("2.00"), out.get(9).previousValue()); // INITIAL_CSAT_AVERAGE <-> INITIAL_CSAT_GRADE_AVG
    }

    @Test
    void normalizesMiddleDotsLooseStemSubmajorAndGuardsYearAndDayNight() {
        assertEquals(
                PreviousAdmission.normDept("전기ㆍ전자ㆍ통신공학부"),
                PreviousAdmission.normDept("전기·전자·통신공학부")
        );
        assertEquals(
                PreviousAdmission.normDept("그리스・불가리아학과"),
                PreviousAdmission.normDept("그리스․불가리아학과")
        );
        assertEquals(
                PreviousAdmission.normDept("말레이‧인도네시아어과"),
                PreviousAdmission.normDept("말레이·인도네시아어과")
        );
        assertEquals(
                PreviousAdmission.looseDept("컴퓨터학부 인공지능컴퓨팅전공"),
                PreviousAdmission.looseDept("컴퓨터학부(인공지능컴퓨팅전공)")
        );
        assertEquals(
                PreviousAdmission.looseDept("우주항공시스템공학부(우주항공공학전공)"),
                PreviousAdmission.looseDept("우주항공시스템공학부-우주항공공학전공")
        );
        assertEquals(
                PreviousAdmission.looseDept("컴퓨터소프트웨어공학과(3)"),
                PreviousAdmission.looseDept("컴퓨터소프트웨어공학과")
        );
        assertEquals(
                PreviousAdmission.looseDept("약학과(6년제)"),
                PreviousAdmission.looseDept("약학과")
        );
        assertEquals(
                PreviousAdmission.looseDept("경영학과(야)"),
                PreviousAdmission.looseDept("경영학과(야간)")
        );
        assertEquals(
                PreviousAdmission.stemDept("기계공학부"),
                PreviousAdmission.stemDept("기계공학과")
        );
        assertNotEquals(
                PreviousAdmission.stemDept("경영학과"),
                PreviousAdmission.stemDept("경영회계계열")
        );
        assertEquals(
                PreviousAdmission.submajorStem("SW융합학부 컴퓨터과학전공"),
                PreviousAdmission.submajorStem("컴퓨터과학전공")
        );
        assertEquals(
                PreviousAdmission.submajorStem("보건학부(물리치료학과)"),
                PreviousAdmission.submajorStem("물리치료학과")
        );
        assertFalse(PreviousAdmission.yearTagsCompatible("건축학과(4년제)", "건축학과(5년제)"));
        assertTrue(PreviousAdmission.yearTagsCompatible("건축학과(4)", "건축학과(4 년제)"));
        assertTrue(PreviousAdmission.yearTagsCompatible("건축학과", "건축학과(5 년제)"));
        assertFalse(PreviousAdmission.dayNightDeptCompatible("수시1차·야간", "경영학과", "경영학과(주)"));
        assertTrue(PreviousAdmission.dayNightDeptCompatible("수시1차·야간", "기계자동차공학부", "기계·자동차공학부"));

        // V4 department normalization & broad stem guards
        assertEquals(
                PreviousAdmission.looseDept("프랑스·아프리카학과"),
                PreviousAdmission.looseDept("프랑스.아프리카학과")
        );
        assertEquals(
                PreviousAdmission.looseDept("자유전공학부(인문사회・자연)"),
                PreviousAdmission.looseDept("자유전공학부(인문사회.자연)")
        );
        assertEquals(
                PreviousAdmission.looseDept("건축학과(5)"),
                PreviousAdmission.looseDept("건축학과(5 년제)")
        );
        assertEquals(
                PreviousAdmission.looseDept("지리학과(인문계열)"),
                PreviousAdmission.looseDept("지리학과(인문)")
        );
        assertEquals(
                PreviousAdmission.looseDept("신소재・반도체융합학부(신소재공학트랙)"),
                PreviousAdmission.looseDept("신소재·반도체융합학부(신소재공학)")
        );
        assertEquals(
                PreviousAdmission.stemDept("자유전공학부"),
                PreviousAdmission.stemDept("자유전공")
        );
        assertEquals(
                PreviousAdmission.stemDept("아시아문화학부(일본어문학전공)"),
                PreviousAdmission.stemDept("아시아문화학부(일본어문학)")
        );
        assertEquals(
                PreviousAdmission.submajorStem("건축학부 건축학전공(5년제)"),
                PreviousAdmission.submajorStem("건축학전공")
        );
        assertEquals(
                PreviousAdmission.submajorStem("건강웰니스학과 스포츠재활전공"),
                PreviousAdmission.submajorStem("스포츠재활전공")
        );
        assertEquals(
                PreviousAdmission.submajorStem("로봇학부AI로봇전공"),
                PreviousAdmission.submajorStem("AI로봇전공")
        );
        assertEquals(
                PreviousAdmission.submajorStem("외식조리학부 외식,조리경영전공"),
                PreviousAdmission.submajorStem("외식,조리경영전공")
        );
        assertNotEquals(
                PreviousAdmission.submajorStem("도시건축학과(5년제)"),
                PreviousAdmission.submajorStem("건축학과(5년제)")
        );
        assertEquals(
                PreviousAdmission.multiSubmajorParent("사회복지학부(사회복지미시전공, 사회복지거시전공)"),
                PreviousAdmission.multiSubmajorParent("사회복지학부")
        );
        assertNotEquals(
                PreviousAdmission.multiSubmajorParent("컴퓨터학부(심화컴퓨팅전공)"),
                PreviousAdmission.multiSubmajorParent("컴퓨터학부")
        );
        assertEquals(
                PreviousAdmission.broadStem("경영학전공"),
                PreviousAdmission.broadStem("경영학부")
        );
        assertEquals(
                PreviousAdmission.broadStem("경영학부(경영학전공)"),
                PreviousAdmission.broadStem("경영학부")
        );
        assertEquals(
                PreviousAdmission.broadStem("일어일문학과"),
                PreviousAdmission.broadStem("일어일문학전공")
        );
        assertEquals(
                PreviousAdmission.broadStem("사회복지과"),
                PreviousAdmission.broadStem("사회복지계열")
        );
        assertEquals("", PreviousAdmission.broadStem("경영계열"));
    }

    @Test
    void canonicalizesStatutoryTrackSynonymsAndVerifiedSchoolRenamesSafely() {
        // General Tier 2B loose track rules
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "기초생활수급자,차상위계층,한부모가족", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "기초생활수급자·차상위계층·한부모가족", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부종합", "농어촌학생", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부종합", "농·어촌학생", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "특성화고교과", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "특성화고", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "특성화고교", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "특성화고교졸업자", "SUSI", false)
        );
        assertNotEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "특성화고동일계", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "특성화고", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "기회균등제", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "기회균등", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "특수교육대상자", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "특수교육", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "기회균형특별", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "기회균형", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부종합", "기회균형(기회균등)", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부종합", "기회균등", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "기회균형(일반)", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "기회균형I(일반)", "SUSI", false)
        );
        assertNotEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "일반I", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "일반II", "SUSI", false)
        );
        assertNotEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "기회균형(일반)", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "일반", "SUSI", false)
        );
        assertEquals(
                PreviousAdmission.canonTrackLoose("학생부교과", "교과", "SUSI", false),
                PreviousAdmission.canonTrackLoose("학생부교과", "일반", "SUSI", false)
        );

        // Verified 2025 -> 2026 school renames & negative guards
        assertEquals("일반", PreviousAdmission.schoolRenamedPriorName("강원대학교", "SUSI", "학생부교과", "일반교과"));
        assertEquals("지역인재", PreviousAdmission.schoolRenamedPriorName("강원대학교", "SUSI", "학생부교과", "지역교과"));
        assertEquals("미래인재I", PreviousAdmission.schoolRenamedPriorName("강원대학교", "SUSI", "학생부종합", "미래인재서류"));
        assertEquals("미래인재II", PreviousAdmission.schoolRenamedPriorName("강원대학교", "SUSI", "학생부종합", "미래인재면접"));
        assertEquals("NUG인재", PreviousAdmission.schoolRenamedPriorName("국립경국대학교", "SUSI", "학생부종합", "바른인재"));
        assertEquals("나비인재II", PreviousAdmission.schoolRenamedPriorName("국립한국교통대학교", "SUSI", "학생부종합", "학생부종합II"));
        assertEquals("과학인재", PreviousAdmission.schoolRenamedPriorName("성균관대학교", "SUSI", "학생부종합", "면접형(과학인재)"));
        assertNull(PreviousAdmission.schoolRenamedPriorName("성균관대학교", "SUSI", "학생부종합", "면접형(성균인재)"));
        assertEquals("협성창의인재", PreviousAdmission.schoolRenamedPriorName("협성대학교", "SUSI", "학생부종합", "협성창의인재II면접"));
        assertNull(PreviousAdmission.schoolRenamedPriorName("협성대학교", "SUSI", "학생부종합", "협성창의인재I서류"));
        assertNull(PreviousAdmission.schoolRenamedPriorName("순천향대학교", "SUSI", "학생부교과", "충청형지역인재"));
    }
}
