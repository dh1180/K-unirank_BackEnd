# 소셜 로그인 환경변수 준비

카카오·네이버·구글 로그인 구현에 사용할 변수 이름과 운영 콜백 주소를 고정한다. 키와 시크릿은 Railway production의 **api 서비스 → Variables**에서 입력한다. frontend나 중지된 member-api 서비스에 넣지 않는다. 소스·문서·로그·NEXT_PUBLIC_ 변수에는 실제 시크릿을 넣지 않는다.

| 제공자 | Client ID 변수 | Client Secret 변수 | Redirect URI 변수 |
|---|---|---|---|
| 카카오 | KAKAO_CLIENT_ID | KAKAO_CLIENT_SECRET | KAKAO_REDIRECT_URI |
| 네이버 | NAVER_CLIENT_ID | NAVER_CLIENT_SECRET | NAVER_REDIRECT_URI |
| 구글 | GOOGLE_CLIENT_ID | GOOGLE_CLIENT_SECRET | GOOGLE_REDIRECT_URI |

카카오 Client ID에는 **REST API 키**를 사용한다. JavaScript 키와 Admin 키는 사용하지 않는다. 네이버는 네이버 로그인 앱의 Client ID/Secret, 구글은 OAuth 2.0 **웹 애플리케이션**의 Client ID/Secret을 사용한다. Google 일반 API 키는 해당하지 않는다.

각 개발자 콘솔에 다음 주소를 각각 등록한다. 중괄호·쉼표·끝 슬래시 없이 아래와 정확히 일치시킨다.

```text
https://k-unirank.com/login/oauth2/code/kakao
https://k-unirank.com/login/oauth2/code/naver
https://k-unirank.com/login/oauth2/code/google
```

## 이번 준비의 범위

- 실제 Client ID/Secret은 빈 입력 자리로 준비하며 기존 값이 있으면 덮어쓰지 않는다.
- 운영 서비스 변수는 배포를 유발하지 않는 방식으로 추가한다. 키 입력 후 실제 로그인 구현을 배포할 때 적용한다.
- 카카오는 기존 Spring 회원 세션과 연결하는 REST 기반 인가 코드 흐름으로 구현했다. KAKAO_LOGIN_ENABLED=true와 frontend의 KAKAO_FRONTEND_ENABLED=true일 때 활성화한다. 네이버·구글은 아직 준비 단계이며 키 입력만으로 로그인되지 않는다. 기존 아이디·비밀번호 로그인은 유지한다.
- 위 도메인은 Next.js frontend로 연결된다. 구현할 때 로그인 시작 경로와 `/login/oauth2/code/{provider}`를 백엔드로 연결하고, Next.js의 끝 슬래시 처리에도 인가 코드와 state가 보존되는지 검증해야 한다.
- 구현 시 state 검증, 기존 회원 세션 발급·취소, 제공자 계정 식별자 매핑과 안전한 계정 연결을 적용한다. 이메일만 같다는 이유로 기존 계정에 자동 연결하지 않는다.

## 공식 문서

- 카카오: https://developers.kakao.com/docs/ko/kakaologin/rest-api
- 네이버: https://developers.naver.com/docs/login/devguide
- 구글: https://developers.google.com/identity/openid-connect/openid-connect

## 카카오 운영 적용

1. `db/social-login.sql`과 `db/social-login-grants.sql`을 DB 소유자로 명시적으로 적용한다. 애플리케이션 기동 시 DDL은 실행하지 않는다.
2. api의 `KAKAO_LOGIN_ENABLED=true`, frontend의 `KAKAO_FRONTEND_ENABLED=true`를 배포와 함께 적용한다. Client ID/Secret은 api에만 둔다.
3. `/oauth2/authorization/kakao/`가 로그인 시작 경로다. 콜백은 등록한 `/login/oauth2/code/kakao`이며 Next.js의 끝 슬래시 정규화 시 code/state가 보존되는지 확인한다.
4. DB에 해시만 저장한 10분짜리 state와 브라우저 전용 HttpOnly/Secure/SameSite=Lax 쿠키를 대조하고 원자적으로 한 번만 소비한다. 취소·만료·재사용·다른 브라우저를 거부한다. 외부 return URL은 허용하지 않는다.
5. 서버에서만 코드를 카카오 토큰으로 교환하고 `/v2/user/me`로 조회한다. 닉네임·이메일 제공이 없으면 명확한 동의 안내로 실패하며, 제공된 이메일의 인증 여부를 별도 보존한다. access/refresh token은 DB에 저장하지 않는다.
6. `(provider,subject)`로 계정을 구분하고 같은 이메일의 기존 회원과 자동 연결하지 않는다. 신규 회원은 사용할 수 없는 비밀번호와 일반 권한으로 생성한다. 소셜 로그인 후에도 기존 서버 측 세션 철회와 계정 정지 검사가 적용된다.
7. 카카오 외부 사이트에서 돌아오는 리다이렉트에서도 회원 세션이 전달되도록 소셜 로그인 세션은 SameSite=Lax를 쓴다. 기존 비밀번호 로그인 세션의 Strict 설정과 모든 쓰기 API의 서비스 인증·Origin 검증은 유지한다.

개인정보: 닉네임·이메일은 소셜 계정 테이블에 저장하고 재로그인 시 갱신한다. 이메일은 해당 소셜 회원의 auth_user에도 반영한다. 마이페이지는 닉네임과 이메일을 표시한다. 제공자 동의 철회·서비스 회원 탈퇴 처리와 공개 개인정보처리방침은 별도 운영 항목이다.
