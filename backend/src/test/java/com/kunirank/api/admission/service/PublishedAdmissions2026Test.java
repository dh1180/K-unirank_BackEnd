package com.kunirank.api.admission.service;

import static org.junit.jupiter.api.Assertions.*;

import com.kunirank.api.admission.dto.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

class PublishedAdmissions2026Test {
    @Test void checksRealInventoryWithoutWritingDuringReads() throws Exception {
        try (var pg = new PostgreSQLContainer<>("postgres:17-alpine")) {
            pg.start();
            verify(new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword())));
        }
    }

    static void verify(JdbcTemplate db) throws Exception {
        var catalog = new PublishedAdmissions2026(db);
        db.execute("""
            CREATE TABLE universities(university_id bigint PRIMARY KEY, name text, is_active boolean);
            CREATE TABLE recruitment_units(recruitment_unit_id bigint PRIMARY KEY, university_id bigint, name text, is_active boolean);
            CREATE TABLE admission_results(university_id bigint, recruitment_unit_id bigint, admission_year integer,
                admission_phase text, selection_category text, selection_name text, recruitment_group text);
            INSERT INTO universities VALUES (30,'경북과학대학교',true),(544,'경동대학교 메트로폴캠퍼스',true),
                (68,'국제예술대학교',true);
            INSERT INTO recruitment_units VALUES (11371,544,'체육학과',true),(11630,68,'실용음악(보컬)',true);
            INSERT INTO admission_results VALUES (68,11630,2026,'SUSI','','정원내 일반전형','수시1차'),
                (544,11371,2026,'SUSI','학생부교과','학생부교과(농어촌학생)','');
            """);
        var all = catalog.additions(2026,30L,null,null,null,null,null,"all");
        assertEquals(53, all.size());
        assertEquals(87, all.stream().mapToInt(r -> r.metrics().size()).sum());
        assertEquals(44, catalog.additions(2026,30L,null,null,null,null,null,"public").size());
        assertEquals(7, catalog.additions(null,null,null,"경북과학대 간호학과","college",null,null,"all").size());
        assertEquals(1, catalog.additions(2026,30L,null,null,null,"JEONGSI",null,"public").size());
        assertEquals("GUIDE_CSAT_LOW", catalog.additions(2026,30L,2026003001L,null,null,"JEONGSI",null,"public")
                .getFirst().metrics().getFirst().code());
        assertTrue(catalog.additions(2025,null,null,null,null,null,null,"all").isEmpty());
        assertEquals(2, catalog.additions(null,null,null,null,"four",null,"practical","public").size());
        var arts = catalog.additions(null,68L,11630L,null,null,null,null,"all");
        assertTrue(arts.stream().anyMatch(r -> r.sharedQuota() && r.recruitmentCount()==null && r.applicantCount()==43));
        assertTrue(catalog.additions(null,68L,null,null,null,null,null,"public").isEmpty());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM admission_results",Integer.class));

        db.execute("""
            INSERT INTO admission_results VALUES (68,11630,2026,'SUSI','','정원외 특별전형(농어촌학생)','수시1차'),
                (544,11371,2026,'SUSI','실기/실적','일반학생','');
            INSERT INTO recruitment_units VALUES (801,30,'간호학과',true);
            INSERT INTO admission_results VALUES (30,801,2026,'SUSI','일반전형','','수시1차 주간');
            """);
        assertEquals(arts.size()-1,catalog.additions(null,68L,null,null,null,null,null,"all").size());
        assertEquals(2,catalog.additions(null,544L,null,null,null,null,null,"all").size());
        assertEquals(6,catalog.additions(null,30L,801L,null,null,null,null,"all").size());
        assertEquals(43,catalog.additions(null,30L,null,null,null,null,null,"public").size());
        assertTrue(catalog.additions(null,30L,2026003001L,null,null,null,null,"all").isEmpty());
        db.update("UPDATE universities SET is_active=false WHERE university_id=30");
        assertTrue(catalog.additions(null,30L,null,null,null,null,null,"all").isEmpty());

        var first = PublishedAdmissions2026.append(new AdmissionPageResponse(2026,all.subList(0,1),2,20,41,3,false),all);
        assertEquals(94,first.totalCount());
        assertEquals(20,first.items().size());
        assertTrue(first.hasNext());
        var last = PublishedAdmissions2026.append(new AdmissionPageResponse(2026,List.of(),4,20,41,3,false),all);
        assertEquals(all.subList(39,53),last.items());
        assertFalse(last.hasNext());
    }

    @Test void safeguardsTheRowKeyAndKeepsExistingScoresAndAggregateRates() throws Exception {
        var catalog = new PublishedAdmissions2026(null);
        var grades = List.of(new AdmissionMetricResponse("CSAT_PERCENTILE_MEAN_70_CUT","백분위",BigDecimal.TEN));
        for (int old : new int[]{4,8}) {
            var original = new AdmissionResultResponse(178025L,2026,544L,"경동대학교 메트로폴캠퍼스",
                    11363L,"유아교육과","JEONGSI","수능","수능(일반학생)","","ADIGA","",old,
                    new BigDecimal("19.670"),null,null,null,grades,null,null,null,false);
            var fixed = catalog.correct(original);
            assertEquals(old==4 ? 3 : 8,fixed.recruitmentCount());
            assertEquals(grades,fixed.metrics());
            if (old==4) assertEquals(59,fixed.applicantCount());
            else assertSame(original,fixed);
        }
        var combined = new AdmissionResultResponse(179671L,2026,29L,"경복대학교",
                9209L,"사회복지과","JEONGSI","일반전형","","정시 주간","PROCOLLEGE","",null,
                new BigDecimal("34.67"),null,null,null,List.of(),null,null,null,false);
        var split = catalog.correct(combined);
        assertEquals(39.50,split.csatCompetitionRate().doubleValue());
        assertEquals(25,split.schoolCompetitionRate().intValue());
        assertEquals(combined.competitionRate(),split.competitionRate());
        assertTrue(split.metrics().isEmpty());
    }
}
