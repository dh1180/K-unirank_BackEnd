package com.kunirank.api.ai.service;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class GradeExpressionTest {
    @ParameterizedTest
    @ValueSource(strings = {"2.85 서울 간호학과", "수도권 컴공 2.85", "2.85로 갈만한 대학",
            "내 신 은 ２．８５", "부산 2 점 85 기계공학과", "2026학년도 수시 2.85 컴공",
            "나 등급은 2 . 85야", "학종:2.85", "2.85 내신으로 부산대", "2.85등급, 2026 교과",
            "내신 2.85 경쟁률 3.0:1", "9등급제 내신 2.85", "수시 2.85 3개 추천", "2.85면 부산대 가능?",
            "2.85 명지대", "2.85 일반전형", "내신 2.85 합격 가능한 학교", "교과 2.85 배재대"})
    void readsUnambiguousGrade(String question) {
        assertEquals(new BigDecimal("2.85"), GradeExpression.parse(question, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"서울 2026학년도", "수시 2차", "수시 3.0 대 1", "수시 3.0:1",
            "경쟁률 3.5", "수시 3단계", "3.2% 모집", "3.2배수", "3.2 학점", "학점 3.2",
            "평점 3.5", "2026년 3월 2일", "3.12 원서접수", "수시 70%컷", "9등급제", "3명",
            "경쟁률 평균 3.5", "수시 3.12 접수 마감", "교과 4대 1", "수시 2.85점", "수시 6회", "교과 3곳"})
    void ignoresNonGrades(String question) {
        assertNull(GradeExpression.parse(question, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.8~3.2 서울 간호학과", "내신 3점대", "3등급 중반", "3.0부터 4.0까지",
            "교과 2.5 또는 3.0", "3.2 3.5", "내신 2.8 또는 내신 3.1", "내신 2.833",
            "10등급", "내신 9.1", "서울 0.5", "수시 3.123", "3.2에서 3.5등급",
            "내신 2.8~3.2 70%컷", "내신 3.2 이하", "2.5등급 이상"})
    void rejectsAmbiguousOrInvalidGradesEvenWhenGradeIsOptional(String question) {
        assertThrows(IllegalArgumentException.class, () -> GradeExpression.parse(question, false));
    }

    @Test
    void gradeOnlyAcceptsCommonCorrectionsButKeepsUnknownSubjects() {
        assertTrue(GradeExpression.gradeOnly("아니아니 수시 3.0이면?"));
        assertTrue(GradeExpression.gradeOnly("내신은 2점8이에요"));
        assertTrue(GradeExpression.gradeOnly("3등급"));
        assertFalse(GradeExpression.gradeOnly("내신 2.8 언어재활"));
        assertFalse(GradeExpression.gradeOnly("수시 3.0:1"));
    }
}
