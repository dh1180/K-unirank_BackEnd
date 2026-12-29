package com.kunirank.api.ai.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kunirank.api.admission.service.GradeComparisonService;
import com.kunirank.api.admission.dto.GradeComparisonResponse;
import com.kunirank.api.ai.dto.AiQuestion;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiQuestionServiceTest {
    private final ObjectMapper json=new ObjectMapper();
    private final AiConversationPolicy policy=new AiConversationPolicy(new ExplicitQuestionPolicy(json),json);
    @Test void knownUniversityDoesNotSpendModelRequestsAndKeepsExactConstraints() {
        var parser=mock(OpenRouterIntentParser.class); var comparisons=mock(GradeComparisonService.class);
        var evidence=mock(AiEvidenceService.class); var guides=mock(OfficialGuideSearch.class);
        var result=empty(new BigDecimal("2.5"),2026);
        when(comparisons.compare(any(),any(),any(),any(),any(),any(),any(),any(),anyInt(),anyInt(),any())).thenReturn(result);
        var response=new AiQuestionService(comparisons,parser,policy,evidence,guides)
                .ask(new AiQuestion.Request("내신 2.5 항공대 컴공 교과 찾아줘",null));
        assertEquals("한국항공대학교",response.context().university());
        verifyNoInteractions(parser);
        verify(comparisons).compare(new BigDecimal("2.5"),null,"student","balanced","near",2,
                "컴퓨터,소프트웨어,컴퓨팅",null,0,5,"한국항공대학교");
        assertTrue(response.evidencePolicy().contains("Spring Boot 조회 결과"));
    }
    @Test void missingRequestedYearNeverSilentlyUsesNewerResults() {
        var comparisons=mock(GradeComparisonService.class);
        when(comparisons.compare(any(),any(),any(),any(),any(),any(),any(),any(),anyInt(),anyInt(),any())).thenReturn(empty(null,2026));
        var response=new AiQuestionService(comparisons,mock(OpenRouterIntentParser.class),policy,mock(AiEvidenceService.class),mock(OfficialGuideSearch.class))
                .ask(new AiQuestion.Request("항공대 2025 컴공 입결 알려줘",5));
        assertEquals(2025,response.admissions().selectedYear()); assertEquals(0,response.admissions().totalCount());
        assertNull(response.filters().grade()); assertEquals("lookup",response.mode());
    }
    @Test void genericGradeSearchDoesNotNeedProviderOrDailyBudget() {
        var parser=mock(OpenRouterIntentParser.class);
        var comparisons=mock(GradeComparisonService.class);
        when(comparisons.compare(any(),any(),any(),any(),any(),any(),any(),any(),anyInt(),anyInt(),any()))
                .thenReturn(empty(new BigDecimal("3.2"),2026));
        var ai = new AiQuestionService(comparisons,parser,policy,mock(AiEvidenceService.class),mock(OfficialGuideSearch.class));
        for (String question : List.of("내신 3.2 수도권 대학 추천해줘", "인서울 3.2로 갈만한 학과 찾아줘",
                "내신 3.2 2026학년도 수시 교과 전체 입결", "부울경 내신 3.2 갈 수 있는 대학 알려줘")) {
            var response = ai.ask(new AiQuestion.Request(question, 5));
            assertEquals(new BigDecimal("3.2"), response.filters().grade(), question);
            assertNull(response.filters().major(),question);
            assertNull(response.filters().university(),question);
        }
        verifyNoInteractions(parser);
    }
    @Test void unfamiliarMajorStillGoesThroughProvider() {
        String question = "내신 3.0 부산 언어재활 관련 전공 찾아줘";
        var parser=mock(OpenRouterIntentParser.class);
        var comparisons=mock(GradeComparisonService.class);
        when(parser.extract(question, 5)).thenReturn(new AiQuestion.Filters(new BigDecimal("3.0"), null,
                "student", "exclude", "near", "부산", "언어재활", null, List.of(), 5));
        when(comparisons.compare(any(),any(),any(),any(),any(),any(),any(),any(),anyInt(),anyInt(),any()))
                .thenReturn(empty(new BigDecimal("3.0"),2026));
        var result = new AiQuestionService(comparisons,parser,policy,mock(AiEvidenceService.class),mock(OfficialGuideSearch.class))
                .ask(new AiQuestion.Request(question,5));
        assertEquals("언어재활",result.filters().major());
        verify(parser).extract(question,5);
    }
    @Test void oversizedComparisonRejectedBeforeDatabaseRead() {
        var comparisons=mock(GradeComparisonService.class);
        var parser=mock(OpenRouterIntentParser.class);
        var ai = new AiQuestionService(comparisons,parser,policy,mock(AiEvidenceService.class),mock(OfficialGuideSearch.class));
        var error = assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> ai.ask(new AiQuestion.Request("지거국 컴공 교과 비교해줘",5)));
        assertEquals(422,error.getStatusCode().value());
        verifyNoInteractions(comparisons,parser);
    }
    static GradeComparisonResponse empty(BigDecimal grade,Integer year) {
        return new GradeComparisonResponse(grade,year,List.of(2026),"student","exclude","all",2,0,0,0,5,false,List.of(),List.of());
    }
}
