package com.kunirank.api.member.service;

import com.kunirank.api.member.security.MemberSecurityStore;
import com.kunirank.api.member.security.MemberSessionService;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class GoogleLoginService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> NEXT = Set.of("/ai/", "/admin/", "/mypage/", "/mypage/history/", "/mypage/compare/");
    private final JdbcTemplate jdbc;
    private final GoogleClient google;
    private final MemberSessionService sessions;

    public GoogleLoginService(JdbcTemplate jdbc, GoogleClient google, MemberSessionService sessions) {
        this.jdbc = jdbc;
        this.google = google;
        this.sessions = sessions;
    }

    private String random() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public record Start(String authorizationUrl, String browserToken) {}
    public record Complete(MemberSessionService.Login login, String next) {}

    public Start start(String next) {
        sessions.requireEnabled();
        google.requireEnabled();
        String state = random(), browser = random();
        String path = NEXT.contains(next == null ? "" : next) ? next : "/mypage/";
        jdbc.update("DELETE FROM kunirank_oauth_states WHERE expires_at<=CURRENT_TIMESTAMP");
        jdbc.update("INSERT INTO kunirank_oauth_states(state_hash,browser_hash,next_path,expires_at) VALUES (?,?,?,CURRENT_TIMESTAMP+interval '10 minutes')",
                MemberSecurityStore.hash(state), MemberSecurityStore.hash(browser), path);
        return new Start(google.authorizationUrl(state), browser);
    }

    public Complete complete(String state, String browser, String code, String error) {
        sessions.requireEnabled();
        google.requireEnabled();
        if (state == null || !state.matches("[A-Za-z0-9_-]{43}") || browser == null || !browser.matches("[A-Za-z0-9_-]{43}")) {
            throw new ResponseStatusException(BAD_REQUEST, "로그인 요청이 만료되었거나 올바르지 않습니다.");
        }
        var paths = jdbc.query(
                "DELETE FROM kunirank_oauth_states WHERE state_hash=? AND browser_hash=? AND expires_at>CURRENT_TIMESTAMP RETURNING next_path",
                (rs, n) -> rs.getString(1), MemberSecurityStore.hash(state), MemberSecurityStore.hash(browser));
        if (paths.size() != 1) {
            throw new ResponseStatusException(BAD_REQUEST, "로그인 요청이 만료되었거나 이미 사용되었습니다.");
        }
        if (error != null && !error.isBlank()) {
            throw new ResponseStatusException(BAD_REQUEST, "구글 로그인이 취소되었습니다.");
        }
        if (code == null || code.isBlank() || code.length() > 2048) {
            throw new ResponseStatusException(BAD_REQUEST, "구글 인증 코드가 없습니다.");
        }
        var profile = google.exchange(code);
        boolean existingSocial = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM kunirank_social_accounts WHERE provider='google' AND subject=?)",
                Boolean.class, profile.subject()));
        if (!existingSocial && profile.email() != null && !profile.email().isBlank()) {
            boolean emailTaken = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM auth_user WHERE lower(email)=lower(?)) "
                            + "OR EXISTS(SELECT 1 FROM kunirank_social_accounts WHERE lower(email)=lower(?))",
                    Boolean.class, profile.email(), profile.email()));
            if (emailTaken) {
                throw new ResponseStatusException(CONFLICT, "이미 같은 이메일로 가입된 계정이 있습니다. 기존 로그인 방식을 이용해 주세요.");
            }
        }
        Long id = jdbc.queryForObject("SELECT kunirank_social_member(?,?,?,?,?)",
                Long.class, "google", profile.subject(), profile.nickname(), profile.email(), profile.verified());
        if (id == null) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "회원 정보를 저장하지 못했습니다.");
        }
        return new Complete(sessions.socialLogin(id), NEXT.contains(paths.getFirst()) ? paths.getFirst() : "/mypage/");
    }
}
