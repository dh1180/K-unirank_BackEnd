package com.kunirank.api.member.service;

import com.kunirank.api.member.security.DjangoPasswordVerifier;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class RegistrationService {
    public record Input(@NotBlank @Size(max=150) @Pattern(regexp="^[\\p{L}\\p{N}_@.+-]+$") String username,
                        @Size(max=254) @Email String email,
                        @io.swagger.v3.oas.annotations.media.Schema(accessMode = io.swagger.v3.oas.annotations.media.Schema.AccessMode.WRITE_ONLY, format = "password")
                        @NotBlank @Size(min=6,max=256) String password,
                        @io.swagger.v3.oas.annotations.media.Schema(accessMode = io.swagger.v3.oas.annotations.media.Schema.AccessMode.WRITE_ONLY, format = "password")
                        @NotBlank @Size(max=256) String passwordConfirm) {}
    private final JdbcTemplate jdbc;
    private final DjangoPasswordVerifier passwords;
    public RegistrationService(JdbcTemplate jdbc, DjangoPasswordVerifier passwords) {this.jdbc=jdbc;this.passwords=passwords;}
    public void create(Input input) {
        if (!input.password().equals(input.passwordConfirm())) fail("비밀번호 확인이 일치하지 않습니다.");
        if (input.password().equalsIgnoreCase(input.username()))
            fail("아이디와 동일한 비밀번호는 사용할 수 없습니다.");
        char[] chars=input.password().toCharArray();
        try {
            String hash=passwords.encode(chars);
            jdbc.queryForObject("SELECT kunirank_register_member(?,?,?)", Long.class,
                    input.username(),hash,input.email()==null?"":input.email());
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"이미 사용 중인 아이디입니다.");
        } finally {Arrays.fill(chars,'\0');}
    }
    private void fail(String detail) {throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,detail);}
}
