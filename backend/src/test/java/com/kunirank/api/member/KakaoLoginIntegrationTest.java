package com.kunirank.api.member;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kunirank.api.member.service.KakaoClient;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.jpa.hibernate.ddl-auto=create-drop","MEMBER_AUTH_ENABLED=true",
        "MEMBER_AUTH_SECRET=integration-only-secret-longer-than-thirty-two-characters","MEMBER_COOKIE_SECURE=false"})
@AutoConfigureMockMvc @Testcontainers
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class KakaoLoginIntegrationTest {
    @Container @ServiceConnection static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:17-alpine");
    @Autowired JdbcTemplate jdbc; @Autowired MockMvc mvc; @Autowired ObjectMapper json;
    @MockitoBean KakaoClient kakao;
    record Flow(String state,String browser) {}
    @BeforeEach void setup() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS auth_user(id SERIAL PRIMARY KEY,username varchar(150) NOT NULL UNIQUE,password varchar(128) NOT NULL,email varchar(254) NOT NULL DEFAULT '',first_name varchar(150) NOT NULL DEFAULT '',last_name varchar(150) NOT NULL DEFAULT '',date_joined timestamptz NOT NULL DEFAULT now(),is_active boolean NOT NULL DEFAULT true,is_staff boolean NOT NULL DEFAULT false,is_superuser boolean NOT NULL DEFAULT false)");
        for(String file:new String[]{"db/member-security.sql","db/social-login.sql"}) {
            var sql=new ResourceDatabasePopulator(new ClassPathResource(file));if(file.endsWith("social-login.sql"))sql.setSeparator(";;");sql.execute(jdbc.getDataSource());
        }
        jdbc.update("DELETE FROM kunirank_oauth_states");jdbc.update("DELETE FROM auth_user");
        when(kakao.authorizationUrl(anyString())).thenAnswer(i->"https://kauth.kakao.com/oauth/authorize?state="+i.getArgument(0));
        when(kakao.exchange(anyString())).thenReturn(new KakaoClient.Profile("123456","카카오닉네임","member@example.com",true));
    }
    Flow start(String next) throws Exception {
        var body=mvc.perform(post("/api/v1/member/oauth/kakao/start").contentType("application/json")
                .content(json.writeValueAsString(Map.of("next",next)))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var data=json.readTree(body);return new Flow(data.path("authorizationUrl").asText().split("state=")[1],data.path("browserToken").asText());
    }
    org.springframework.test.web.servlet.ResultActions complete(Flow f,String code) throws Exception {
        return mvc.perform(post("/api/v1/member/oauth/kakao/complete").contentType("application/json")
                .content(json.writeValueAsString(Map.of("state",f.state(),"browserToken",f.browser(),"code",code))));
    }
    @Test void rejectsDuplicateEmailAndCreatesNonAdminAccountForNewEmailWithRevocableSession() throws Exception {
        Long existingId=jdbc.queryForObject("INSERT INTO auth_user(username,password,email,is_staff,is_superuser) VALUES ('existing-google','!','member@example.com',false,false) RETURNING id",Long.class);
        jdbc.update("INSERT INTO kunirank_social_accounts(provider,subject,user_id,nickname,email,email_verified) VALUES ('google','g-1',?,'구글유저','member@example.com',true)",existingId);
        complete(start("/ai/"),"dup-code").andExpect(status().isConflict());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM auth_user",Integer.class));

        when(kakao.exchange(anyString())).thenReturn(new KakaoClient.Profile("123456","카카오닉네임","fresh@example.com",true));
        var result=complete(start("/ai/"),"valid-code").andExpect(status().isOk()).andExpect(jsonPath("$.next").value("/ai/"))
                .andReturn().getResponse();
        String cookie=result.getHeader("Set-Cookie");assertNotNull(cookie);assertTrue(cookie.contains("HttpOnly"));assertTrue(cookie.contains("SameSite=Lax"));
        Cookie session=new Cookie("kunirank_member",cookie.split(";")[0].split("=",2)[1]);
        mvc.perform(get("/api/v1/member/me").cookie(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("카카오닉네임")).andExpect(jsonPath("$.email").value("fresh@example.com"))
                .andExpect(jsonPath("$.admin").value(false));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM auth_user",Integer.class));
        assertTrue(jdbc.queryForObject("SELECT password FROM auth_user WHERE username LIKE 'oauth_%'",String.class).startsWith("!"));
        mvc.perform(post("/api/v1/member/logout").cookie(session)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/member/me").cookie(session)).andExpect(status().isUnauthorized());
    }
    @Test void rejectsWrongBrowserReplayAndExpiredStateBeforeCallingProvider() throws Exception {
        var f=start("https://attacker.test/");
        complete(new Flow(f.state(),"x".repeat(43)),"code").andExpect(status().isBadRequest());verify(kakao,never()).exchange(anyString());
        complete(f,"code").andExpect(status().isOk()).andExpect(jsonPath("$.next").value("/mypage/"));
        complete(f,"code").andExpect(status().isBadRequest());verify(kakao,times(1)).exchange(anyString());
        var expired=start("/mypage/");jdbc.update("UPDATE kunirank_oauth_states SET expires_at=now()-interval '1 minute'");
        complete(expired,"code").andExpect(status().isBadRequest());verify(kakao,times(1)).exchange(anyString());
    }
    @Test void repeatLoginRefreshesProfileWithoutDuplicateUserAndDisabledUsersRemainBlocked() throws Exception {
        complete(start("/mypage/"),"code1").andExpect(status().isOk());
        when(kakao.exchange(anyString())).thenReturn(new KakaoClient.Profile("123456","바뀐닉네임","new@example.com",false));
        complete(start("/mypage/"),"code2").andExpect(status().isOk());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM auth_user",Integer.class));
        assertEquals("바뀐닉네임",jdbc.queryForObject("SELECT nickname FROM kunirank_social_accounts",String.class));
        assertEquals("new@example.com",jdbc.queryForObject("SELECT email FROM auth_user",String.class));
        assertFalse(jdbc.queryForObject("SELECT email_verified FROM kunirank_social_accounts",Boolean.class));
        jdbc.update("UPDATE auth_user SET is_active=false");
        complete(start("/mypage/"),"code3").andExpect(status().isUnauthorized());
    }
    @Test void cancellationConsumesStateAndDoesNotCreateAccount() throws Exception {
        var f=start("/mypage/");
        mvc.perform(post("/api/v1/member/oauth/kakao/complete").contentType("application/json")
                .content(json.writeValueAsString(Map.of("state",f.state(),"browserToken",f.browser(),"error","access_denied"))))
                .andExpect(status().isBadRequest());
        complete(f,"code").andExpect(status().isBadRequest());verify(kakao,never()).exchange(anyString());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM auth_user",Integer.class));
    }
}
