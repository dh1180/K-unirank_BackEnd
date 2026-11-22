package com.kunirank.api.member.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
class KakaoClientTest {
    private final ObjectMapper json=new ObjectMapper();
    @Test void requiresNicknameAndEmailWithoutInventingVerification() throws Exception {
        var p=KakaoClient.parse(json.readTree("{\"id\":123,\"kakao_account\":{\"profile\":{\"nickname\":\"닉네임\"},\"email\":\"user@example.com\"}}"));
        assertEquals("123",p.subject());assertEquals("닉네임",p.nickname());assertFalse(p.verified());
        assertThrows(ResponseStatusException.class,()->KakaoClient.parse(json.readTree("{\"id\":123,\"kakao_account\":{\"profile\":{\"nickname\":\"닉네임\"}}}")));
        assertThrows(ResponseStatusException.class,()->KakaoClient.parse(json.readTree("{\"id\":0}")));
    }
    @Test void disabledOrWrongCallbackNeverStartsLogin() {
        assertThrows(ResponseStatusException.class,()->new KakaoClient("id","secret","https://evil.test",true).authorizationUrl("state"));
        assertThrows(ResponseStatusException.class,()->new KakaoClient("id","secret","https://k-unirank.com/login/oauth2/code/kakao",false).authorizationUrl("state"));
    }
}
