package com.kunirank.api.university;

import com.kunirank.api.university.entity.University;
import com.kunirank.api.admission.entity.RecruitmentUnit;
import com.kunirank.api.admission.repository.RecruitmentUnitRepository;
import com.kunirank.api.university.repository.UniversityRepository;
import com.kunirank.api.university.repository.UniversityCampusRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class UniversityApiIntegrationTest {

    // An isolated temporary PostgreSQL database: never the production DATABASE_URL.
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UniversityRepository repository;
    @Autowired
    private RecruitmentUnitRepository unitRepository;
    @Autowired private UniversityCampusRepository campusRepository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        unitRepository.deleteAll();
        campusRepository.deleteAll();
        repository.deleteAll();
        repository.saveAll(List.of(
                new University("Alpha University", "서울", true),
                new University("Beta University", "부산", true),
                new University("Gamma University", "서울", false)
        ));
    }

    @Test
    void listReturnsOnlyActiveUniversitiesAndKeepsStablePages() throws Exception {
        mockMvc.perform(get("/api/v1/universities")
                        .param("page", "0").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("Alpha University"))
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));

        mockMvc.perform(get("/api/v1/universities")
                        .param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].name").value("Beta University"))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void searchFiltersByNameAndRegionWithoutShowingInactiveSchools() throws Exception {
        mockMvc.perform(get("/api/v1/universities")
                        .param("q", "alpha").param("region", "서울"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Alpha University"));

        mockMvc.perform(get("/api/v1/universities")
                        .param("q", "Gamma"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }

    @Test
    void regionsIncludesEveryActiveStoredRegionIncludingJeonnamAndGwangju() throws Exception {
        repository.save(new University("전남 테스트 대학","전남광주특별광역시",true));
        repository.save(new University("충북 테스트 대학","충청북도",true));
        repository.save(new University("비활성 지역 대학","비활성 지역",false));
        mockMvc.perform(get("/api/v1/universities/regions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@=='전남광주특별광역시')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@=='충청북도')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@=='비활성 지역')]").isEmpty());
    }

    @Test
    void rejectsInvalidPageSize() throws Exception {
        mockMvc.perform(get("/api/v1/universities").param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void directoryMatchesOnlyActiveMajorsAndKeepsUnfilteredUnitCounts() throws Exception {
        var alpha = repository.findByActiveTrueOrderByNameAsc().getFirst();
        unitRepository.saveAll(List.of(
                new RecruitmentUnit(alpha, "간호학과", "보건대학", true),
                new RecruitmentUnit(alpha, "경영학과", "상경대학", true),
                new RecruitmentUnit(alpha, "폐지학과", "구대학", false)));
        mockMvc.perform(get("/api/v1/universities/directory").param("major", "간호"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].name").value("Alpha University"))
                .andExpect(jsonPath("$[0].majorMatch").value(true))
                .andExpect(jsonPath("$[0].unitCount").value(2))
                .andExpect(jsonPath("$[1].majorMatch").value(false))
                .andExpect(jsonPath("$[1].unitCount").value(0));
        for (String text : List.of("폐지학과", "%", "_", "")) {
            mockMvc.perform(get("/api/v1/universities/directory").param("major", text))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].majorMatch").value(false));
        }
    }

    @Test
    void detailReturnsActiveUniversityAndOnlyActiveUnits() throws Exception {
        var alpha = repository.findAll().stream()
                .filter(university -> university.getName().equals("Alpha University"))
                .findFirst().orElseThrow();
        unitRepository.save(new RecruitmentUnit(alpha, "컴퓨터공학과", "공과대학", true));
        unitRepository.save(new RecruitmentUnit(alpha, "폐지학과", "공과대학", false));

        mockMvc.perform(get("/api/v1/universities/{id}", alpha.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Alpha University"))
                .andExpect(jsonPath("$.region").value("서울"))
                .andExpect(jsonPath("$.units.length()").value(1))
                .andExpect(jsonPath("$.units[0].name").value("컴퓨터공학과"));
    }

    @Test
    void detailReturns404ForInactiveOrUnknownUniversity() throws Exception {
        var inactive = repository.findAll().stream()
                .filter(university -> university.getName().equals("Gamma University"))
                .findFirst().orElseThrow();
        mockMvc.perform(get("/api/v1/universities/{id}", inactive.getId()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/universities/{id}", 999999L))
                .andExpect(status().isNotFound());
    }

    @Test
    void treatsSqlWildcardsAsLiteralSearchCharacters() throws Exception {
        mockMvc.perform(get("/api/v1/universities").param("q", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));
    }
    @Test
    void campusAddressesAreDeduplicatedAndLinkBothWaysWithoutMatchingDifferentSchools() throws Exception {
        var main=repository.save(new University("중앙대학교","서울",true));
        var campus=repository.save(new University("중앙대학교 다빈치캠퍼스","경기",true));
        var different=repository.save(new University("중앙승가대학교","경기",true));
        var inactive=repository.save(new University("중앙대학교 폐지캠퍼스","경기",false));
        jdbc.update("UPDATE universities SET address=? WHERE university_id=?","서울특별시 동작구 흑석로 84 (중앙대학교)",main.getId());
        jdbc.update("UPDATE universities SET address=? WHERE university_id=?","경기도 안성시 대덕면 서동대로 4726",campus.getId());
        jdbc.update("INSERT INTO university_campuses(university_id,source,campus_name,address) VALUES (?,?,?,?)",main.getId(),"ADIGA","서울캠퍼스","서울 동작구 흑석로 84");
        jdbc.update("INSERT INTO university_campuses(university_id,source,campus_name,address) VALUES (?,?,?,?)",campus.getId(),"CAREER_NET","제2캠퍼스","경기 안성시 대덕면 서동대로 4726 (중앙대학교)");
        for(var university:List.of(main,campus))mockMvc.perform(get("/api/v1/universities/{id}",university.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.campuses.length()").value(2))
                .andExpect(jsonPath("$.campuses[?(@.universityId=="+main.getId()+")]").isNotEmpty())
                .andExpect(jsonPath("$.campuses[?(@.universityId=="+campus.getId()+")]").isNotEmpty())
                .andExpect(jsonPath("$.campuses[?(@.universityId=="+different.getId()+")]").isEmpty())
                .andExpect(jsonPath("$.campuses[?(@.universityId=="+inactive.getId()+")]").isEmpty());
    }
    @Test
    void kangwonIncludesFiveVerifiedCampusAddressesEvenWhenOnlyOneUniversityPageExists() throws Exception {
        var university=repository.save(new University("강원대학교","강원",true));
        mockMvc.perform(get("/api/v1/universities/{id}",university.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.campuses.length()").value(5))
                .andExpect(jsonPath("$.campuses[?(@.label=='도계캠퍼스')].address").value("강원특별자치도 삼척시 도계읍 황조길 346"))
                .andExpect(jsonPath("$.campuses[?(@.label=='강릉캠퍼스')].sourceUrl").isNotEmpty());
    }
}
