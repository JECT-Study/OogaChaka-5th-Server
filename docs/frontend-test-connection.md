# 공식 웹의 테스트 서버 연결

## 브라우저 요청

정확한 `https://oogachaka.app` origin은 `/api/**`에서 항상 허용한다.
`Access-Control-Allow-Origin: https://oogachaka.app`과
`Access-Control-Allow-Credentials: true`를 함께 응답하므로 공식 클라이언트의 기존
Axios `withCredentials: true`로 성공·오류 JSON을 읽을 수 있다.
인증은 기존 JSON/Bearer 토큰 방식이며 쿠키 발급이나 세션 인증을 추가하지 않는다.

공식 origin은 `FrontendWeb`에 고정되어 있고 `SecurityConfig`가 출처를 정확히 비교한다.
`CORS_ALLOWED_ORIGINS` 또는 개인 설정 목록에 이 주소가 없어도 동작한다.
그 외 출처는 기존 목록과 credentials 미허용 정책을 그대로 사용한다.
허용 메서드(GET/POST/PUT/PATCH/DELETE/OPTIONS), 헤더(Authorization/Content-Type/Accept),
max-age 3600과 `/api/**` 적용 범위도 유지한다.

- 프로필 미지정 시 `local`이다. 개인 `application-local.properties`의 명시적 목록은
  일반 출처 목록 전체를 대체한다. 파일이 없으면 기존 localhost:5173·Capacitor 기본 목록을 쓴다.
- `dev`도 기존 일반 출처 기본 목록을 사용한다. `CORS_ALLOWED_ORIGINS`는 일반 출처 목록 전체를 대체한다.
- `prod`는 기존처럼 `CORS_ALLOWED_ORIGINS`를 명시해야 한다. 그 목록에 공식 웹을 생략해도
  공식 웹의 고정 정책은 적용되며, 일반 출처에는 credentials 허용이 전파되지 않는다.
- 직접 Spring 속성 override도 일반 목록에 적용된다. 새 환경변수는 추가하지 않는다.
- Compose와 배포 workflow는 기본 `dev` 프로필이다. `deploy.sh`가 SSM에서 가져오는
  `.env.runtime`의 일반 목록은 계속 존중한다. 실제 배포나 SSM 변경은 하지 않는다.

## 소셜 로그인

프론트는 API 서버를 대상으로 `GET /api/v1/auth/{provider}/authorize`를 호출한다.
브라우저가 자동으로 보내는 `Origin`이 정확히 공식 웹이면 다음 주소를 선택한다.

| 공급자 | 공식 웹 code/state 수신 주소 | 기존 클라이언트 |
| --- | --- | --- |
| Google | `https://oogachaka.app/auth/callback/google` | 기존 `GOOGLE_REDIRECT_URI`, 기본 `http://localhost:5173/auth/callback/google` |
| Kakao | `https://oogachaka.app/auth/callback/kakao` | 기존 `KAKAO_REDIRECT_URI`, 기본 `http://localhost:5173/auth/callback/kakao` |
| Naver | 기존 제공자 설정을 사용한다. 새 웹 콜백을 지정하지 않는다. | 기존 `NAVER_REDIRECT_URI`; client-id가 비면 비활성 |

이 선택은 local/dev/prod에 동일하게 적용한다. 공식 origin이 아닌 기존 로컬·네이티브·설정 출처와
Origin 없는 호출은 기존 제공자 설정을 사용한다. 임의의 callback URI나 Host로 주소를 만들지 않는다.
공식 웹 콜백은 체크인한 고정값이므로 환경변수의 기존 콜백을 바꾸지 않고 같은 서버에서 병행할 수 있다.

`SocialLoginService`가 선택한 주소를 provider·PKCE verifier와 함께 Redis의 일회용 state에 보관한다.
token 교환은 그 state의 주소를 사용하므로 완료 요청의 origin이 달라도 authorize의 `redirect_uri`와
바이트 단위로 같다. 기존 형식으로 발급된 짧은 수명의 state도 기존 설정 주소로 소비한다.
provider-bound GETDEL 소비, Google/Kakao S256 PKCE와 Naver의 state/비활성 조건은 유지한다.

프론트가 구현·배포할 절차는 다음과 같다.

1. authorize 응답의 `data.state`를 로그인 시도별로 보관하고 `data.authorizationUrl`을 연다.
2. 위 Google·Kakao 콜백 페이지에서 code/state 또는 제공자 오류를 받는다. 보관한 state와 일치하지 않으면 중단한다.
3. `POST /api/v1/auth/social-login`에 JSON `provider`, `code`, `state`를 보내고
   응답의 `data.userId`, `data.isNewUser`, `data.tokens`를 기존 방식으로 처리한다.
4. 로그인 후 화면 이동은 프론트가 결정한다. 백엔드는 새 이동 목적지나 HTTP 리다이렉트를 추가하지 않는다.

두 API는 기존 `ApiResponse` JSON을 반환한다. 제공자 콘솔에도 위 고정 HTTPS 주소를 정확히 등록해야 한다.
콘솔 등록과 실제 제공자 로그인, 프론트 콜백 페이지 배포는 별도로 완료해야 한다.

## 공식 프론트 근거와 확인 범위

[공식 프론트 저장소](https://github.com/JECT-Study/OogaChaka-5th-Client)의 homepage는
`https://oogachaka.app`이다. 확인한 main `a03c0693e47d984d4ca3bd597c512c94c5c0242d`와
release `da8f754d46ab1d3a0281563154af228e330d2004`의 관련 소스는 같다.
`src/service/api.ts`는 API_URL/API_BASE_URL/빈 주소 순의 설정과 `withCredentials: true`를 사용한다.
실제 API 서버 주소는 프론트 배포 설정에서 지정해야 한다.

확인한 프론트에는 로그인 시작·콜백·로그인 후 이동 구현이 없다.
`src/app/page.tsx`, `src/lib/role.ts`, `src/constants/routes.ts`의 `/parent`·`/child` 이동은
개발 역할에 따른 root 이동이며 로그인 완료 계약이 아니다.
`capacitor.config.ts`는 `webDir: 'out'`이고, iOS의 일반 URL 전달 이외에 OAuth 복귀 처리와
Android OAuth intent filter는 없다. 네이티브 OAuth 복귀도 별도 프론트 작업이다.
README의 개발 포트는 3000이지만 기존 백엔드 로컬 계약을 사용할 때는 5173으로 실행한다.

2026-12-01 UTC 공개 root/참조 JS의 읽기 전용 GET에서도 위 Axios 설정을 확인했다.
같은 날 공식 호스트의 세 `/auth/callback/{google,kakao,naver}` 경로는 code/state 없는 GET에서
404였다. 이 관찰은 배포 Git SHA나 공급자 콘솔 등록을 증명하지 않는다.

회귀 검사는 실제 Security 필터의 공식·기존 출처 정책과 프로필 override, state의 URI 보존·이전 형식
호환을 다룬다. MVC/단위 테스트에서 대체한 DB·Redis·제공자는 실제 연동으로 표현하지 않는다.
별도 격리 실행에서는 실제 백엔드·MySQL·Redis 및 전용 브라우저를 사용하고 제공자 HTTP만 대역으로 둔다.
