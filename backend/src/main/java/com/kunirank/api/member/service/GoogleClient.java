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
public class GoogleClient {
    public record Profile(String subject, String nickname, String email, boolean verified) {}

    private final String clientId, secret, redirect;
    private final boolean enabled;
    private final RestClient http;

    public GoogleClient(@Value("${GOOGLE_CLIENT_ID:}") String clientId,
                        @Value("${GOOGLE_CLIENT_SECRET:}") String secret,
                        @Value("${GOOGLE_REDIRECT_URI:}") String redirect,
                        @Value("${GOOGLE_LOGIN_ENABLED:true}") boolean enabled) {
        this.clientId = clientId;
        this.secret = secret;
        this.redirect = redirect;
        this.enabled = enabled;
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public void requireEnabled() {
        if (!enabled || clientId.isBlank() || secret.isBlank()
                || !"https://k-unirank.com/login/oauth2/code/google".equals(redirect)) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "구글 로그인을 준비 중입니다.");
        }
    }

    public String authorizationUrl(String state) {
        requireEnabled();
        return org.springframework.web.util.UriComponentsBuilder
                .fromUriString("https://accounts.google.com/o/oauth2/v2/auth")
                .queryParam("response_type", "code")
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", redirect)
                .queryParam("scope", "openid email profile")
                .queryParam("state", state)
                .queryParam("prompt", "select_account")
                .build().encode().toUriString();
    }

    public Profile exchange(String code) {
        requireEnabled();
        try {
            var form = new LinkedMultiValueMap<String, String>();
            form.add("grant_type", "authorization_code");
            form.add("client_id", clientId);
            form.add("client_secret", secret);
            form.add("redirect_uri", redirect);
            form.add("code", code);
            var token = http.post().uri("https://oauth2.googleapis.com/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(JsonNode.class);
            String access = token == null ? "" : token.path("access_token").asText("");
            if (access.isBlank()) throw new IllegalArgumentException();
            var user = http.get().uri("https://openidconnect.googleapis.com/v1/userinfo")
                    .headers(h -> h.setBearerAuth(access))
                    .retrieve().body(JsonNode.class);
            return parse(user);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            // Do not include provider responses, codes, tokens or secrets in logs/errors.
            throw new ResponseStatusException(BAD_GATEWAY, "구글 인증을 완료하지 못했습니다. 다시 시도해 주세요.");
        }
    }

    static Profile parse(JsonNode user) {
        if (user == null) {
            throw new ResponseStatusException(BAD_GATEWAY, "구글 회원 정보를 확인하지 못했습니다.");
        }
        String sub = user.path("sub").asText("").strip();
        if (sub.isEmpty() || sub.length() > 128) {
            throw new ResponseStatusException(BAD_GATEWAY, "구글 회원 정보를 확인하지 못했습니다.");
        }
        String email = user.path("email").asText("").strip();
        if (email.isEmpty() || email.length() > 254 || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY, "구글 이메일 정보 제공에 동의해 주세요.");
        }
        String name = user.path("name").asText("").strip();
        if (name.isEmpty()) {
            name = email.substring(0, email.indexOf('@'));
        }
        if (name.length() > 150) {
            name = name.substring(0, 150);
        }
        boolean verified = user.path("email_verified").asBoolean(false);
        return new Profile(sub, name, email, verified);
    }
}
