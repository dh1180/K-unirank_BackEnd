package com.kunirank.api.member.controller;

import com.kunirank.api.member.service.GoogleLoginService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/member/oauth/google")
public class GoogleLoginController {
    private final GoogleLoginService service;
    private final boolean secure;

    public GoogleLoginController(GoogleLoginService service, @Value("${MEMBER_COOKIE_SECURE:true}") boolean secure) {
        this.service = service;
        this.secure = secure;
    }

    public record StartInput(@Size(max = 80) String next) {}
    public record Input(@Size(max = 100) String state, @Size(max = 100) String browserToken,
                        @Size(max = 2048) String code, @Size(max = 100) String error) {}
    public record Result(String next) {}

    @PostMapping("/start")
    public GoogleLoginService.Start start(@Valid @RequestBody StartInput input) {
        return service.start(input.next());
    }

    @PostMapping("/complete")
    public Result complete(@Valid @RequestBody Input input, HttpServletResponse response) {
        var result = service.complete(input.state(), input.browserToken(), input.code(), input.error());
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from("kunirank_member", result.login().token())
                .httpOnly(true).secure(secure).sameSite("Lax").path("/").maxAge(Duration.ofHours(1)).build().toString());
        return new Result(result.next());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<java.util.Map<String, String>> error(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode())
                .body(java.util.Map.of("detail", ex.getReason() == null ? "구글 로그인에 실패했습니다." : ex.getReason()));
    }
}
