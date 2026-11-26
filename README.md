# K-unirank BackEnd

[![Live](https://img.shields.io/badge/Live-k--unirank.com-3182F6?style=flat-square)](https://k-unirank.com)
[![Swagger](https://img.shields.io/badge/OpenAPI-Swagger%20UI-85EA2D?style=flat-square&logo=swagger&logoColor=000)](https://k-unirank.com/swagger-ui/index.html)
[![Java](https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&logo=openjdk&logoColor=fff)](https://openjdk.org)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.6-6DB33F?style=flat-square&logo=springboot&logoColor=fff)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-Railway-4169E1?style=flat-square&logo=postgresql&logoColor=fff)](https://www.postgresql.org)

대한민국 전국 **363개 4년제·전문대학** 입시결과·공시 지표·Glicko-2 대학 선호도 투표·회원·AI 입결 검색을 단일 Spring Boot 프로세스로 제공하는 **[K-unirank](https://k-unirank.com)**의 **통합 REST API 서버** 저장소입니다.

## 저장소 구성

| 구성 요소 | 저장소 | 기술 스택 | 상태 |
|---|---|---|---|
| **BackEnd** | [K-unirank_BackEnd](https://github.com/dh1180/K-unirank_BackEnd) | Java 21 · Spring Boot 3.5.6 · Gradle · PostgreSQL | **운영 중 (Railway)** |
| **FrontEnd** | [K-unirank_FrontEnd](https://github.com/dh1180/K-unirank_FrontEnd) | Next.js 16 · React 19 · TypeScript | **운영 중 (Railway)** |
| AI (초기 프로토타입) | [K-unirank_AI](https://github.com/dh1180/K-unirank_AI) | FastAPI | Spring `api`로 통합 후 중지 보존 |
| 기존 서비스 | [K-unirank_v2](https://github.com/dh1180/K-unirank_v2) | Django 5.2 | 전환 완료 후 중지 보존 |

---

## 아키텍처 & 핵심 기능

Railway의 단일 `api` 서비스(`SPRING_PROFILES_ACTIVE=railway-unified`)가 조회·회원·VS 투표·AI 입결 검색·관리자 통계를 모두 처리합니다.

- **입결 · 대학 · 공시 지표 조회 API**
  - 전국 363개 대학 프로필, 멀티·이원화 캠퍼스 주소 양방향 연결, 지역 필터, 5만 4천+건 공개 입시결과 검색 및 9등급제 내신 비교.
  - 공식 모집요강·반영기준 데이터(`adiga-admission-criteria-2026.json`): 308개 대학 공식 안내 페이지 및 **798건 실검증 공식 PDF** 연동.
  - 데이터 정제 정책: 비의치한약수 이중 1.0 이상치 제외, 소수 과목 선택 반영 대학 입결 순위 보류(`—`) 및 공식 근거 공개.
  - 대학알리미 7대 공시 지표(취업률·평균 등록금·장학금·기숙사 수용률·교육비·교원당 학생 수·전임교원 확보율) 순위 API.
- **VS 대학 선호도 투표 & Glicko-2 랭킹 (v2)**
  - 대진 서명(`VS_SIGNING_SECRET`), 세션 피로도 감쇠, RD 보존 및 신뢰도 보정 순위, 행 잠금·교착 재시도 기반 평점 갱신.
  - 5회 이상 선택 시 개인 TOP10 결과(`/result/<uuid>/`) 생성 및 공유.
- **회원 인증 · 보안 · 관리자 통계**
  - 일반 회원가입(Django PBKDF2-SHA256 호환, `SECURITY DEFINER` 함수 기반 최소 권한 DB 역할 분리), Google OAuth, 카카오 소셜 로그인.
  - 관심 대학·학과 저장, 개인 투표 기록, **2단계 회원 탈퇴 (`POST /api/v1/member/withdraw`)**, 관리자 운영 통계 콘솔 API.
- **AI 입결 검색 (Spring 내장)**
  - OpenRouter 기반 LLM 연동(호출·동시성·타임아웃·단가 상한 적용), Java 대학군·지역·전형 정책 검증, 공식 모집요강 PDF 근거 검색, 장애 시 결정적 DB 조회 폴백.
- **OpenAPI / Swagger UI**
  - [https://k-unirank.com/swagger-ui/index.html](https://k-unirank.com/swagger-ui/index.html) 에서 그룹별 공개 조회 API 스키마 제공.

---

## 주요 API 엔드포인트

```http
GET  /api/v1/universities?q=서울&page=0&size=20
GET  /api/v1/universities/{id}
GET  /api/v1/universities/regions
GET  /api/v1/admissions/results?year=2026
GET  /api/v1/admissions/universities/{id}
GET  /api/v1/admissions/units/{id}
GET  /api/v1/admissions/compare?grade=2.5
GET  /api/v1/boards/overall/ranking
GET  /api/v1/boards/overall/next
POST /api/v1/boards/overall/vote
POST /api/v1/ai/questions
POST /api/v1/member/withdraw
GET  /api/v1/seo/urls
GET  /actuator/health
```

---

## 로컬 실행 및 테스트

JDK 21과 PostgreSQL이 필요합니다. Gradle은 별도 설치 없이 내장 Wrapper(`gradlew` / `gradlew.bat`)를 사용합니다.

```bash
export DB_JDBC_URL='jdbc:postgresql://localhost:5433/kunirank'
export DB_USER='kunirank_readonly'
export DB_PASSWORD='YOUR_LOCAL_PASSWORD'
cd backend
./gradlew bootRun
```

`spring.jpa.hibernate.ddl-auto=validate`로 기존 운영 DB 스키마를 변경하지 않고 정합성만 검증합니다.

```bash
cd backend
./gradlew test bootJar
```

- 통합 테스트는 **JUnit 5 + PostgreSQL Testcontainers** 기반으로 격리 실행됩니다.
- 배포 및 환경 변수 상세는 [Railway 배포 문서](docs/RAILWAY_DEPLOYMENT.md) 및 [전환 계획](docs/MIGRATION_PLAN.md)을 참조하세요.

## 보안 및 운영 원칙

- 프런트엔드 BFF는 Railway 사설 내부 주소(`API_INTERNAL_URL`)와 서비스 토큰(`VS_FRONTEND_TOKEN`, `AI_FRONTEND_TOKEN` 등)을 서버 측에서만 사용합니다.
- DB 권한은 최소 권한 원칙을 따르며, 가입·탈퇴 등 민감한 쓰기는 고정 `SECURITY DEFINER` 함수를 통해서만 허용합니다.
- `/support/` 비공개 정책(404)을 유지합니다.

## PR · 커밋 컨벤션

[Contextory_BackEnd PR #10](https://github.com/kau-likelion-14th-hackathon/Contextory_BackEnd/pull/10) 형식을 따릅니다 (`feat:` / `fix:` 커밋, `[Feat]` / `[Fix]` PR 제목, 변경 사항·테스트 결과 명시).
