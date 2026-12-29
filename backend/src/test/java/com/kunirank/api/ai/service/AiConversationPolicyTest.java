package com.kunirank.api.ai.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kunirank.api.ai.dto.AiQuestion;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class AiConversationPolicyTest {
    final ObjectMapper json=new ObjectMapper();
    final AiConversationPolicy policy=new AiConversationPolicy(new ExplicitQuestionPolicy(json),json);
    AiQuestion.Filters ask(String q,AiQuestion.Context context) {return policy.resolve(new AiQuestion.Request(q,5,context));}
    @Test void regionalBalanceAppliesToNamedStudentSearchesAndHonorsExplicitScope() {
        var request=new AiQuestion.Request("경희대와 중앙대 경영학과 교과 입결 비교",5);
        var filters=policy.resolve(request);
        var context=AiConversationPolicy.context(filters,request,true);
        assertEquals("balanced",filters.special());
        assertNull(context.special());
        assertEquals("경영학과",filters.major());
        assertEquals("경영",ask("경영으로",context).major());
        assertEquals("exclude",ask("경영학과 교과 입결",null).special());
        assertEquals("exclude",ask("전체 대학",context).special());
        assertEquals("exclude",ask("학종으로",context).special());
        assertEquals("exclude",ask("지역균형 전형 빼고",context).special());
        assertEquals("exclude",ask("특별전형 제외",context).special());
        assertEquals("balanceOnly",ask("지역균형만",context).special());
        assertEquals("balanced",ask("지역균형 포함",context).special());
        var strict=new AiQuestion.Request("일반전형만",5,context);
        var restricted=AiConversationPolicy.context(policy.resolve(strict),strict,true);
        assertEquals("exclude",ask("2025년은?",restricted).special());
        assertEquals("balanced",ask("새 질문 경희대 교과 입결",restricted).special());
    }
    @Test void gradeIsOptionalAndNotInvented() {
        var f=ask("항공대 컴공 입결 알려줘",null);
        assertNull(f.grade()); assertEquals("all",f.scope()); assertEquals("한국항공대학교",f.university());
    }
    @Test void followupChangesOnlyExplicitConditions() {
        var first=ask("내신 2.8 2026 항공대 서울 경기 컴공 교과 찾아줘",null);
        var next=ask("학종으로 바꿔줘",AiConversationPolicy.context(first));
        assertEquals(first.grade(),next.grade()); assertEquals(first.year(),next.year());
        assertEquals(first.region(),next.region()); assertEquals(first.major(),next.major()); assertEquals("holistic",next.track());
        next=ask("서울만 보여줘",AiConversationPolicy.context(next)); assertEquals("서울",next.region());
        next=ask("전체 지역 전체 학과 등급 없이 조회",AiConversationPolicy.context(next));
        assertNull(next.region()); assertNull(next.major()); assertNull(next.grade());
    }
    @Test void gradeCorrectionSwitchesFromLookupToNearAndPreservesTheGroup() {
        var first=ask("지거국 2026 입결", null);
        assertNull(first.grade());
        assertEquals("all", first.scope());
        assertEquals(9, first.university().split(",").length);
        var context=AiConversationPolicy.context(first);
        for(String q:new String[]{"아니아니 수시 3.0", "수시3.0", "교과 3점0", "3.0", "수시 3.0이면?", "3.0 수시"}) {
            var next=ask(q,context);
            assertEquals(new BigDecimal("3.0"),next.grade(),q);
            assertEquals("near",next.scope(),q);
            assertEquals(first.university(),next.university(),q);
            assertEquals(first.year(),next.year(),q);
        }
        assertEquals("all",ask("수시 3.0 전체 등급",context).scope());
        var changed=ask("학종 3.25",context);
        assertEquals("holistic",changed.track());
        assertEquals(new BigDecimal("3.25"),changed.grade());
        var reset=ask("등급 없이",AiConversationPolicy.context(changed));
        assertNull(reset.grade());
        assertEquals("all",reset.scope());
    }

    @Test void shorthandDoesNotTreatCountsRoundsDatesOrRatiosAsGrades() {
        var context=AiConversationPolicy.context(ask("지거국 입결",null));
        for(String q:new String[]{"수시 1차", "수시 2차", "수시 3명", "수시 3개", "수시 2026학년도",
                "수시 3.0:1", "수시 3.0 대 1", "수시 경쟁률 3.0", "수시 3합", "수시 3단계"})
            assertNull(ask(q,context).grade(),q);
        for(String q:new String[]{"수시 3.0~3.5","수시 3.0 또는 4.0","수시 3.0 4.0","수시 3.123",
                "수시 0.5","수시 9.5","수시 10.0","수시 5등급제","정시 3.0"})
            assertEquals(422,assertThrows(ResponseStatusException.class,()->ask(q,context),q).getStatusCode().value(),q);
    }

    @Test void resetDoesNotLeakPreviousUniversityOrGrade() {
        var first=ask("항공대 내신 2.8 컴공",null);
        var next=ask("새로 검색 가천대 간호학과 입결",AiConversationPolicy.context(first));
        assertNull(next.grade()); assertEquals("가천대학교",next.university()); assertFalse(next.major().contains("컴퓨터"));
    }

    @Test void relativeExclusionsOnlyNarrowThePreviousRegion() {
        var context = AiConversationPolicy.context(ask("내신 2.8 수도권 간호학과 학종",null));
        var narrowed = ask("서울 빼고", context);
        assertEquals("경기,인천", narrowed.region());
        assertEquals(context.major(), narrowed.major());
        assertEquals("holistic", narrowed.track());
        var one = ask("경기도 제외", AiConversationPolicy.context(narrowed));
        assertEquals("인천", one.region());
        assertEquals(422, assertThrows(ResponseStatusException.class,
                () -> ask("인천 제외", AiConversationPolicy.context(one))).getStatusCode().value());
        assertEquals("부산", ask("서울 말고 부산", context).region());
        assertNull(ask("지역 상관없이", context).region());
    }

    @Test void nationwideExclusionsAreNeverDiscarded() {
        var context = AiConversationPolicy.context(ask("서울 컴공 입결",null));
        for (String q : new String[]{"전국 서울 제외", "전체 지역 서울 빼고", "모든지역 서울 제외"}) {
            var selected = ask(q,context);
            assertNotNull(selected.region(),q);
            assertEquals(16,selected.region().split(",").length,q);
            assertFalse(selected.region().contains("서울"),q);
        }
        assertEquals(16,ask("전국 서울 제외 간호학과 입결", null).region().split(",").length);
        assertNull(ask("전국",context).region());
    }

    @Test void explicitCorrectionsReplaceOneKnownConditionAtATime() {
        var context = AiConversationPolicy.context(ask("2025 가천대 내신 2.8 컴공 학종",null));
        var next = ask("가천대 말고 항공대로",context);
        assertEquals("한국항공대학교", next.university());
        assertEquals(context.major(),next.major());
        assertEquals("holistic", next.track());
        assertEquals(2026,ask("2025 말고 2026",context).year());
        assertNull(ask("2025 말고 최신으로",context).year());
        assertEquals(new BigDecimal("3.1"),ask("2.8이 아니라 3.1",context).grade());
        assertThrows(ResponseStatusException.class, () -> ask("가천대 말고",context));
        assertThrows(ResponseStatusException.class, () -> ask("항공대 말고 서울대",context));
        assertThrows(ResponseStatusException.class, () -> ask("항공대 대신 서울대",context));
        assertThrows(ResponseStatusException.class, () -> ask("가천대 말고 간호학과",context));
        assertThrows(ResponseStatusException.class, () -> ask("2025 말고 2026 2027",context));
    }

    @Test void shortCommandsResetOnlyTheRequestedFilter() {
        var context = AiConversationPolicy.context(ask("내신 3.1 항공대 컴공 2026 학종 특별전형 포함 전체등급",null));
        assertEquals("all",context.scope());
        assertEquals("near",ask("내 등급 근처만",context).scope());
        assertEquals("all",ask("교과로",context).scope());
        assertEquals("exclude",ask("일반전형만",context).special());
        assertNull(ask("등급없이",context).grade());
        assertNull(ask("전체학과",context).major());
        assertNull(ask("대학 상관없이",context).university());
        assertNull(ask("최신으로",context).year());
        assertEquals(2025,ask("2025 최신 자료",context).year());
        var fresh = ask("새로검색 간호학과",context);
        assertNull(fresh.university());
        assertNull(fresh.grade());
        assertNull(fresh.year());
        assertEquals("student",fresh.track());
        assertEquals("간호",fresh.major());
    }
    @Test void gradeAmbiguityAndUnsupportedConditionsStillFailClosed() {
        for(String q:new String[]{"항공대 내신 2.8 3.5등급", "항공대 5등급제 2등급", "항공대 정시 백분위 95", "국립대만 내신 2.8"})
            assertThrows(ResponseStatusException.class,()->ask(q,null),q);
    }
    @Test void compactQueriesDoNotConfuseDepartmentsRegionsOrCutPercentages() {
        assertEquals("국어국문학",ask("서울대국어국문학과",null).major());
        assertEquals("기계",ask("컴퓨터공학과 말고 기계공학과 보여줘",null).major());
        assertEquals("연세대학교,고려대학교",ask("연대랑고대 경영 비교",null).university());
        assertEquals("서울",ask("서울 대학교 중에서 간호학과",null).region());
        assertEquals("서울,대전",ask("서울 대전 간호",null).region());
        assertEquals(new BigDecimal("3.2"),ask("수시 3.2 2026 70%컷 컴공",null).grade());
        assertNull(ask("수시 26년도 간호 70%컷",null).grade());
        assertThrows(ResponseStatusException.class, () -> ask("５등급제 내신 ２．２ 서울 간호학과",null));
    }
    @Test void forgedContextIsRejectedBeforeDatabaseAccess() {
        var context=new AiQuestion.Context(new BigDecimal("10"),2026,"student","exclude","near","서울",null,null);
        assertEquals(422,assertThrows(ResponseStatusException.class,()->ask("컴공 찾아줘",context)).getStatusCode().value());
    }
    @Test void documentQuestionUsesPriorSchoolButExplicitYearWins() {
        var first=ask("항공대 2026 컴공 입결",null);
        var next=ask("2027 수능최저는?",AiConversationPolicy.context(first));
        assertEquals("한국항공대학교",next.university()); assertEquals(2027,next.year()); assertNull(next.grade());
        assertTrue(policy.documents("최저는?"));
    }
    @Test void officialDocumentsHaveRealPageCitationsAndNeverSubstituteYearOrSchool() {
        var guides=new OfficialGuideSearch(json);
        var result=guides.answer(ask("항공대 2027 수능최저 알려줘",null),"항공대 2027 수능최저 알려줘");
        assertFalse(result.passages().isEmpty());
        result.passages().forEach(p->{assertEquals(2027,p.year());assertTrue(p.page()>=43 && p.page()<=51);assertTrue(p.sourceUrl().startsWith("https://ibhak.kau.ac.kr/"));assertTrue(p.sourceUrl().endsWith("#page="+p.page()));});
        var specific=guides.answer(ask("항공대 2027 학교장추천 수능최저",null),"항공대 2027 학교장추천 수능최저");
        assertFalse(specific.passages().isEmpty());
        specific.passages().forEach(p->assertTrue(p.page()>=47 && p.page()<=51));
        assertTrue(guides.answer(ask("항공대 2026 수능최저 알려줘",null),"최저").passages().isEmpty());
        assertFalse(guides.answer(ask("건국대 2027 면접 알려줘",null),"면접").passages().isEmpty());
        assertTrue(guides.answer(ask("건국대 2026 면접 알려줘",null),"면접").passages().isEmpty());
    }
}
