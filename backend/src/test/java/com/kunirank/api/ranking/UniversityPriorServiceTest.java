package com.kunirank.api.ranking;

import com.kunirank.api.ranking.service.Glicko2;
import com.kunirank.api.ranking.service.UniversityPriorService;
import com.kunirank.api.ranking.service.UniversityPriorService.SchoolKind;
import com.kunirank.api.university.entity.University;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UniversityPriorServiceTest {

    @Test
    void classifiesFourYearCollegesAndCyberUniversitiesAccurately() {
        University snu = new University("서울대학교", "서울", true);
        University kaist = new University("한국과학기술원", "대전", true);
        University cauDavinci = new University("중앙대학교 다빈치캠퍼스", "경기", true);
        University snue = new University("서울교육대학교", "서울", true);
        University inhaTech = new University("인하공업전문대학", "인천", true);
        University dongwon = new University("동원과학기술대학교", "경남", true);
        University cyber = new University("서울사이버대학교", "서울", true);

        assertEquals(SchoolKind.FOUR_YEAR, UniversityPriorService.classifyKind(snu, false));
        assertEquals("4년제", UniversityPriorService.resolveBadge(snu, SchoolKind.FOUR_YEAR));

        assertEquals(SchoolKind.FOUR_YEAR, UniversityPriorService.classifyKind(kaist, false));
        assertEquals("이공계특성화", UniversityPriorService.resolveBadge(kaist, SchoolKind.FOUR_YEAR));

        assertEquals("4년제 · 캠퍼스", UniversityPriorService.resolveBadge(cauDavinci, SchoolKind.FOUR_YEAR));
        assertEquals("교육대", UniversityPriorService.resolveBadge(snue, SchoolKind.FOUR_YEAR));

        assertEquals(SchoolKind.COLLEGE, UniversityPriorService.classifyKind(inhaTech, false));
        // Even if name ends with 과학기술대학교, PROCOLLEGE source classifies it as COLLEGE
        assertEquals(SchoolKind.COLLEGE, UniversityPriorService.classifyKind(dongwon, true));
        assertEquals("전문대", UniversityPriorService.resolveBadge(dongwon, SchoolKind.COLLEGE));

        assertEquals(SchoolKind.CYBER_OPEN, UniversityPriorService.classifyKind(cyber, false));
        assertEquals("사이버·원격", UniversityPriorService.resolveBadge(cyber, SchoolKind.CYBER_OPEN));
    }

    @Test
    void jeongsiAndSusiPriorCurvesMaintainRealisticTierHierarchy() {
        double sky = UniversityPriorService.jeongsiPercentileToRating(96.5);
        double ssk = UniversityPriorService.jeongsiPercentileToRating(93.5);
        double jkh = UniversityPriorService.jeongsiPercentileToRating(90.5);
        double kss = UniversityPriorService.jeongsiPercentileToRating(85.5);
        double reg = UniversityPriorService.jeongsiPercentileToRating(65.0);
        double low4 = UniversityPriorService.jeongsiPercentileToRating(45.0);
        double topCollege = UniversityPriorService.collegeGradeToRating(2.0);

        assertTrue(sky > 1850);
        assertTrue(sky - kss >= 180, "SKY vs ~85% percentile gap should exceed 180 pts to prevent 2-vote flips");
        assertTrue(sky > ssk && ssk > jkh && jkh > kss && kss > reg && reg > low4);
        assertTrue(topCollege < 1390 && topCollege > 1300);

        double susiStrong = UniversityPriorService.susiGradeToRating(1.8);
        double susiMid = UniversityPriorService.susiGradeToRating(2.5);
        double susiLower = UniversityPriorService.susiGradeToRating(4.5);
        assertTrue(susiStrong > susiMid && susiMid > susiLower);
    }

    @Test
    void seededCappedRatingPreventsEarlyScheduleLuckExplosions() {
        assertEquals(1714.0, Glicko2.seededCappedRating(1700.0, 1850.0, 3, 1.0), 1e-8);
        assertEquals(1711.0, Glicko2.seededCappedRating(1700.0, 1850.0, 25, 1.0), 1e-8);
        assertEquals(1708.0, Glicko2.seededCappedRating(1700.0, 1850.0, 60, 1.0), 1e-8);
    }
}
