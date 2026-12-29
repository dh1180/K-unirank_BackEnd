package com.kunirank.api.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kunirank.api.ai.dto.AiQuestion;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Synthetic regression examples, including controls. No provider or DB access. */
class AdmissionQueryExamplesTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AiConversationPolicy conversation = new AiConversationPolicy(new ExplicitQuestionPolicy(json), json);

    @Test
    void everyCatalogNameIsDistinctFromARegionMajorAndAdmissionsTrack() throws Exception {
        var schools = new java.util.TreeSet<String>();
        try (var input = getClass().getResourceAsStream("/ai/question-catalog.json")) {
            for (var entry : json.readTree(input).path("aliases")) {
                for (var school : entry) schools.add(school.asText());
            }
        }
        for (String name : schools) {
            var single = conversation.resolve(new AiQuestion.Request(name + " 입결", 5));
            assertEquals(name, single.university(), name);
            assertNull(single.region(), name);
            assertNull(single.major(), name);
            assertNull(single.grade(), name);
            assertNull(single.year(), name);
            assertEquals("student", single.track(), name);
            var combined = conversation.resolve(new AiQuestion.Request(name + " 컴공 2026학년도 학종 입결", 5));
            assertEquals(name, combined.university(), name);
            assertNull(combined.region(), name);
            assertEquals("컴퓨터,소프트웨어,컴퓨팅", combined.major(), name);
            assertEquals("holistic", combined.track(), name);
            assertEquals(2026, combined.year(), name);
            assertNull(combined.grade(), name);
        }
    }

    // question | grade | year | track | region | department keywords | university
    @TestFactory
    Stream<DynamicTest> extractExactConditions() {
        return """
                내신 3.2 수도권 컴공 교과 찾아줘|3.2||student|서울,경기,인천|컴퓨터,소프트웨어,컴퓨팅|
                수시 2.8 부산대 경영학과|2.8||student||경영학과|부산대학교
                2026 서울 간호학과 학종||2026|holistic|서울|간호|
                울산대 기계공학과 입결|||student||기계|울산대학교
                내신 3.0 경상대 간호 교과|3.0||student||간호|경상국립대학교
                한양대 에리카 2025 컴공||2025|student||컴퓨터,소프트웨어,컴퓨팅|한양대학교 ERICA캠퍼스
                2.85 부산대 전자공학과 학종|2.85||holistic||전자|부산대학교
                인천 간호학과 3.24|3.24||student|인천|간호|
                내신 ２．８ 서울 컴공 ２０２６학년도|2.8|2026|student|서울|컴퓨터,소프트웨어,컴퓨팅|
                26학년도 인서울 심리학과 학종||2026|holistic|서울|심리|
                25년도 부산대 교과 간호||2025|student||간호|부산대학교
                26년 경북대 물리치료학과||2026|student||물리치료|경북대학교
                2026 울산대 화공 교과 입결||2026|student||화학공학,화공|울산대학교
                내신 2.6 부산 화학공학과|2.6||student|부산|화학공학,화공|
                경상국립대 산업공학과 수시|||student||산업공학,산업시스템공학,산업경영공학|경상국립대학교
                3.1등급 산공 수도권|3.1||student|서울,경기,인천|산업공학,산업시스템공학,산업경영공학|
                부산대 인공 지능 학과 입결|||student||인공지능,AI|부산대학교
                경희대 AI학과 학종|||holistic||인공지능,AI|경희대학교
                내신 3.1 경기 물치 교과|3.1||student|경기|물리치료|
                서울시립대 행정학과 교과|||student||행정학|서울시립대학교
                내신 2.7 부산대 국어국문학과|2.7||student||국어국문학|부산대학교
                서울대 간호학과랑 경영학과|||student||간호,경영|서울대학교
                내신 2.1 간호학과와 국어국문학과|2.1||student||간호,국어국문학|
                연대 컴공 학종|||holistic||컴퓨터,소프트웨어,컴퓨팅|연세대학교
                고대 경영 입결|||student||경영|고려대학교
                연대랑 고대 경영학과 비교|||student||경영학과|연세대학교,고려대학교
                경희대와 중앙대 경영학과 교과 입결 비교|||student||경영학과|경희대학교,중앙대학교
                부산 울산 경남 기계 학종|||holistic|부산,울산,경남|기계|
                부울경 기계공학과 교과|||student|부산,울산,경남|기계|
                충청권 간호학과 수시|||student|대전,세종,충북,충남|간호|
                내신 3.0 수도권 서울 빼고 전자|3.0||student|경기,인천|전자|
                전국 서울 제외 간호학과|||student|경기,인천,부산,대구,광주,대전,울산,세종,강원,충북,충남,전북,전남,경북,경남,제주|간호|
                서울 대학 중 간호학과|||student|서울|간호|
                부산 대학교들 컴공 수시|||student|부산|컴퓨터,소프트웨어,컴퓨팅|
                서울대 2026학년도 수시 1차 경영||2026|student||경영|서울대학교
                """.lines().map(line -> line.split("\\|", -1)).map(fields -> DynamicTest.dynamicTest(fields[0], () -> {
            var f = conversation.resolve(new AiQuestion.Request(fields[0], 5));
            var actual = Stream.of(f.grade(), f.year(), f.track(), f.region(), f.major(), f.university())
                    .map(value -> value == null ? "" : value.toString()).toList();
            assertEquals(java.util.Arrays.asList(fields).subList(1, 7), actual, fields[0]);
        }));
    }
}
