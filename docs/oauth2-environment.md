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
- 현재 백엔드에 OAuth2 Client/Spring Security 의존성과 로그인 핸들러가 없으므로 이 변수만 입력해도 소셜 로그인이 시작되지는 않는다. 기존 아이디·비밀번호 로그인은 그대로 유지한다.
- 위 도메인은 Next.js frontend로 연결된다. 구현할 때 로그인 시작 경로와 `/login/oauth2/code/{provider}`를 백엔드로 연결하고, Next.js의 끝 슬래시 처리에도 인가 코드와 state가 보존되는지 검증해야 한다.
- 구현 시 state 검증, 기존 회원 세션 발급·취소, 제공자 계정 식별자 매핑과 안전한 계정 연결을 적용한다. 이메일만 같다는 이유로 기존 계정에 자동 연결하지 않는다.

## 공식 문서

- 카카오: https://developers.kakao.com/docs/ko/kakaologin/rest-api
- 네이버: https://developers.naver.com/docs/login/devguide
- 구글: https://developers.google.com/identity/openid-connect/openid-connect
