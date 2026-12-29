package com.kunirank.api.ai;
import com.kunirank.api.ai.service.AiQuestionService;
import com.kunirank.api.ai.dto.AiQuestion;
import static org.junit.jupiter.api.Assertions.*;
import com.kunirank.api.admission.entity.*;
import com.kunirank.api.admission.repository.*;
import com.kunirank.api.university.entity.University;
import com.kunirank.api.university.repository.UniversityRepository;
import java.math.BigDecimal;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest @Testcontainers @Transactional
@TestPropertySource(properties="spring.jpa.hibernate.ddl-auto=validate")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AiEvidenceIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:17-alpine").withInitScript("production-schema-fixture.sql");
    @Autowired AiQuestionService ai;
    @Autowired UniversityRepository schools;
    @Autowired RecruitmentUnitRepository units;
    @Autowired AdmissionSourceRepository sources;
    @Autowired AdmissionResultRepository results;
    @Autowired AdmissionMetricRepository metrics;
    private University school;
    private AdmissionSource universitySource;
    private RecruitmentUnit unit(String name) {return units.save(new RecruitmentUnit(school,name,"",true));}
    private void add(RecruitmentUnit unit,AdmissionSource source,String category,String selection,String c50,String c70) {
        var result=results.save(new AdmissionResult(source,school,unit,2026,"SUSI",category,selection));
        metrics.save(new AdmissionMetric(result,"STUDENT_GRADE_50_CUT",new BigDecimal(c50),"등급"));
        metrics.save(new AdmissionMetric(result,"STUDENT_GRADE_70_CUT",new BigDecimal(c70),"등급"));
    }
    @Test
    void gradeFreeLookupKeepsBothCutsAndSourceEvidenceWithoutInventingGaps() {
        school=schools.save(new University("한국항공대학교","경기",true));
        universitySource=sources.save(new AdmissionSource(school,2026,"UNIVERSITY","https://ibhak.kau.ac.kr/official"));
        add(unit("컴퓨터공학과"),universitySource,"학생부교과","일반","2.0","2.6");
        add(unit("컴퓨터보안학과"),universitySource,"학생부교과","일반","1.0","1.0");
        var reply=ai.ask(new com.kunirank.api.ai.dto.AiQuestion.Request("항공대 2026 컴공 교과 입결 알려줘",5));
        org.junit.jupiter.api.Assertions.assertNull(reply.admissions().grade());
        org.junit.jupiter.api.Assertions.assertEquals(1,reply.admissions().items().size());
        var row=reply.admissions().items().get(0);
        org.junit.jupiter.api.Assertions.assertNull(row.gap());
        org.junit.jupiter.api.Assertions.assertNull(row.absoluteGap());
        org.junit.jupiter.api.Assertions.assertEquals(0,new BigDecimal("2.6").compareTo(row.cut70()));
        org.junit.jupiter.api.Assertions.assertEquals("https://ibhak.kau.ac.kr/official",reply.evidence().get(0).sourceUrl());
        org.junit.jupiter.api.Assertions.assertEquals("lookup",reply.mode());
    }

    @Test
    void correctedSusiGradeFiltersActualRowsAfterGroupLookup() {
        school=schools.save(new University("강원대학교","강원",true));
        universitySource=sources.save(new AdmissionSource(school,2026,"UNIVERSITY","https://admission.kangwon.ac.kr/"));
        add(unit("의예과"),universitySource,"학생부교과","일반교과전형","1.00","1.00");
        add(unit("기계공학과"),universitySource,"학생부교과","일반교과전형","2.80","3.10");
        add(unit("경영학과"),universitySource,"학생부교과","일반교과전형","3.40","3.51");
        var first=ai.ask(new AiQuestion.Request("지거국 2026 입결",5));
        assertEquals("lookup",first.mode());
        assertEquals(3,first.admissions().items().size());
        assertEquals("의예과",first.admissions().items().get(0).recruitmentUnitName());
        var corrected=ai.ask(new AiQuestion.Request("아니아니 수시 3.0",5,first.context()));
        assertEquals("comparison",corrected.mode());
        assertEquals(first.context().university(),corrected.context().university());
        assertEquals(2026,corrected.context().year());
        assertEquals(0,new BigDecimal("3.0").compareTo(corrected.admissions().grade()));
        assertEquals("near",corrected.admissions().scope());
        assertEquals(1,corrected.admissions().items().size());
        assertEquals("기계공학과",corrected.admissions().items().get(0).recruitmentUnitName());
        assertFalse(corrected.summary().contains("등급 없이"));
        assertEquals("comparison",ai.ask(new AiQuestion.Request("내 등급과 비교해줘",5,corrected.context())).mode());
    }
    @Test
    void businessComparisonKeepsRegionalBalanceAndBothSchoolsAcrossFollowUps() {
        school=schools.save(new University("경희대학교","서울",true));
        universitySource=sources.save(new AdmissionSource(school,2026,"UNIVERSITY","https://iphak.khu.ac.kr/"));
        var khu=unit("경영회계계열");
        add(khu,universitySource,"학생부교과","지역균형전형","1.84","1.89");
        add(unit("산업경영공학과"),universitySource,"학생부교과","지역균형전형","1.20","1.30");
        add(unit("Hospitality경영학과"),universitySource,"학생부교과","일반전형","1.40","1.50");
        add(khu,universitySource,"학생부교과","지역균형(농어촌)","2.00","2.10");
        add(khu,universitySource,"학생부교과","특성화고교졸업자","2.20","2.30");

        school=schools.save(new University("중앙대학교","서울",true));
        universitySource=sources.save(new AdmissionSource(school,2026,"UNIVERSITY","https://admission.cau.ac.kr/"));
        var cau=unit("경영학부(경영학전공)");
        add(cau,universitySource,"학생부교과","지역균형전형","1.74","1.75");
        add(unit("경영학부(글로벌금융전공)"),universitySource,"학생부교과","지역균형전형","1.30","1.40");
        add(cau,universitySource,"학생부교과","지역인재","2.00","2.10");
        add(cau,universitySource,"학생부교과","학교장추천","2.20","2.30");
        add(cau,universitySource,"학생부종합","지역균형전형","2.50","2.60");

        var first=ai.ask(new AiQuestion.Request("경희대와 중앙대 경영학과 교과 입결 비교",5));
        assertBusinessComparison(first,2026,"balanced",null,1);
        assertEquals(2,first.evidence().size());
        for(var item:first.schools()) {
            var row=item.admissions().items().get(0);
            boolean kyungHee=item.name().equals("경희대학교");
            assertEquals(0,new BigDecimal(kyungHee?"1.84":"1.74").compareTo(row.cut50()));
            assertEquals(0,new BigDecimal(kyungHee?"1.89":"1.75").compareTo(row.cut70()));
        }
        var general=ai.ask(new AiQuestion.Request("일반전형만",5,first.context()));
        assertBusinessComparison(general,2026,"exclude","exclude",0);
        var included=ai.ask(new AiQuestion.Request("지역균형 포함",5,general.context()));
        assertBusinessComparison(included,2026,"balanced","balanced",1);
        var all=ai.ask(new AiQuestion.Request("특별전형 포함",5,included.context()));
        assertBusinessComparison(all,2026,"all","all",3);
        var only=ai.ask(new AiQuestion.Request("지역균형만",5,all.context()));
        assertBusinessComparison(only,2026,"balanceOnly","balanceOnly",1);
        var missing=ai.ask(new AiQuestion.Request("2025학년도",5,only.context()));
        assertBusinessComparison(missing,2025,"balanceOnly","balanceOnly",0);
    }

    private static void assertBusinessComparison(AiQuestion.Response reply,int year,String special,
                                                  String contextSpecial,int rowsPerSchool) {
        assertEquals("schools",reply.mode());
        assertEquals(Boolean.TRUE,reply.context().comparing());
        assertEquals(special,reply.filters().special());
        assertEquals(contextSpecial,reply.context().special());
        assertEquals(year,reply.context().year());
        assertEquals(2,reply.schools().size());
        assertEquals(Set.of("경희대학교","중앙대학교"),
                reply.schools().stream().map(AiQuestion.School::name).collect(Collectors.toSet()));
        for(var item:reply.schools()) {
            var data=item.admissions();
            assertEquals(year,data.selectedYear());
            assertEquals(rowsPerSchool,data.totalCount(),item.name());
            assertEquals(rowsPerSchool,data.items().size(),item.name());
            for(var row:data.items()) {
                assertEquals(item.name(),row.universityName());
                assertEquals("학생부교과",row.selectionCategory());
                assertEquals(item.name().equals("경희대학교")?"경영회계계열":"경영학부(경영학전공)",row.recruitmentUnitName());
                if (!special.equals("all")) assertEquals("지역균형전형",row.selectionName());
            }
        }
    }

    @Test
    void schoolComparisonKeepsEachSchoolsRowsAndDoesNotSubstituteRequestedYear() {
        school=schools.save(new University("한국항공대학교","경기",true));
        universitySource=sources.save(new AdmissionSource(school,2026,"UNIVERSITY","https://ibhak.kau.ac.kr/official"));
        add(unit("컴퓨터공학과"),universitySource,"학생부교과","일반","2.0","2.6");
        var reply=ai.ask(new com.kunirank.api.ai.dto.AiQuestion.Request("항공대 가천대 2026 컴공 교과 비교해줘",5));
        org.junit.jupiter.api.Assertions.assertEquals("schools",reply.mode());
        org.junit.jupiter.api.Assertions.assertEquals(2,reply.schools().size());
        for(var schoolReply:reply.schools()) {
            org.junit.jupiter.api.Assertions.assertEquals(2026,schoolReply.admissions().selectedYear());
            schoolReply.admissions().items().forEach(row->org.junit.jupiter.api.Assertions.assertEquals(schoolReply.name(),row.universityName()));
        }
        var missing=ai.ask(new com.kunirank.api.ai.dto.AiQuestion.Request("항공대 2025 컴공 입결 알려줘",5));
        org.junit.jupiter.api.Assertions.assertTrue(missing.admissions().items().isEmpty());
        org.junit.jupiter.api.Assertions.assertEquals(2025,missing.admissions().selectedYear());
    }

}
