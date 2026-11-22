package com.kunirank.api.member.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
public class KakaoClient {
    public record Profile(String subject,String nickname,String email,boolean verified) {}
    private final String clientId,secret,redirect;
    private final boolean enabled;
    private final RestClient http;
    public KakaoClient(@Value("${KAKAO_CLIENT_ID:}") String clientId,
                       @Value("${KAKAO_CLIENT_SECRET:}") String secret,
                       @Value("${KAKAO_REDIRECT_URI:}") String redirect,
                       @Value("${KAKAO_LOGIN_ENABLED:false}") boolean enabled) {
        this.clientId=clientId;this.secret=secret;this.redirect=redirect;this.enabled=enabled;
        var factory=new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http=RestClient.builder().requestFactory(factory).build();
    }
    public void requireEnabled() {
        if(!enabled || clientId.isBlank() || secret.isBlank()
                || !"https://k-unirank.com/login/oauth2/code/kakao".equals(redirect))
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"카카오 로그인을 준비 중입니다.");
    }
    public String authorizationUrl(String state) {
        requireEnabled();
        return org.springframework.web.util.UriComponentsBuilder.fromUriString("https://kauth.kakao.com/oauth/authorize")
                .queryParam("response_type","code").queryParam("client_id",clientId)
                .queryParam("redirect_uri",redirect).queryParam("scope","profile_nickname,account_email")
                .queryParam("state",state).build().encode().toUriString();
    }
    public Profile exchange(String code) {
        requireEnabled();
        try {
            var form=new LinkedMultiValueMap<String,String>();
            form.add("grant_type","authorization_code");form.add("client_id",clientId);
            form.add("client_secret",secret);form.add("redirect_uri",redirect);form.add("code",code);
            var token=http.post().uri("https://kauth.kakao.com/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(JsonNode.class);
            String access=token==null?"":token.path("access_token").asText("");
            if(access.isBlank()) throw new IllegalArgumentException();
            var user=http.get().uri("https://kapi.kakao.com/v2/user/me").headers(h->h.setBearerAuth(access))
                    .retrieve().body(JsonNode.class);
            return parse(user);
        } catch (ResponseStatusException ex) {throw ex;}
        catch (Exception ex) {
            // Do not include provider responses, codes, tokens or secrets in logs/errors.
            throw new ResponseStatusException(BAD_GATEWAY,"카카오 인증을 완료하지 못했습니다. 다시 시도해 주세요.");
        }
    }
    static Profile parse(JsonNode user) {
        if(user==null || !user.path("id").isIntegralNumber() || !user.path("id").canConvertToLong() || user.path("id").asLong()<=0)
            throw new ResponseStatusException(BAD_GATEWAY,"카카오 회원 정보를 확인하지 못했습니다.");
        var account=user.path("kakao_account");
        String nickname=account.path("profile").path("nickname").asText("").strip();
        String email=account.path("email").asText("").strip();
        if(nickname.isEmpty() || nickname.length()>150 || email.isEmpty() || email.length()>254
                || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY,"카카오 닉네임과 이메일 제공에 동의해 주세요.");
        return new Profile(user.path("id").asText(),nickname,email,
                account.path("is_email_valid").asBoolean(false) && account.path("is_email_verified").asBoolean(false));
    }
}
