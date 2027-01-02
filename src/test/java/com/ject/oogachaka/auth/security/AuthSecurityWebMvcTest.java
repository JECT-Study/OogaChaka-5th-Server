package com.ject.oogachaka.auth.security;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.auth.controller.AuthController;
import com.ject.oogachaka.auth.dto.AuthorizationResponse;
import com.ject.oogachaka.auth.dto.TokenResponse;
import com.ject.oogachaka.auth.enums.AuthProvider;
import com.ject.oogachaka.auth.enums.TokenType;
import com.ject.oogachaka.auth.service.SocialLoginService;
import com.ject.oogachaka.auth.service.TokenService;
import com.ject.oogachaka.auth.token.JwtClaims;
import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.family.controller.FamilyController;
import com.ject.oogachaka.family.service.ChildJoinResult;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.config.CorsProperties;
import com.ject.oogachaka.global.config.SecurityConfig;
import com.ject.oogachaka.global.controller.HealthController;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 실제 MVC·Security 설정으로 API의 공개 범위, 인증 응답과 CORS를 검증한다. JWT 검증과 업무 서비스는 목 객체로 대체한다. */
@WebMvcTest(controllers = {AuthController.class, FamilyController.class, HealthController.class, AuthSecurityWebMvcTest.ProbeController.class},
    properties = "app.cors.allowed-origins=http://localhost:5173,capacitor://localhost,http://localhost,https://localhost,https://configured.example")
@ActiveProfiles("dev")
@Import({SecurityConfig.class, JsonSecurityHandler.class, GlobalExceptionHandler.class,
    AuthSecurityWebMvcTest.PropertiesConfig.class, AuthController.class, FamilyController.class, HealthController.class,
    AuthSecurityWebMvcTest.ProbeController.class})
class AuthSecurityWebMvcTest {

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private JwtTokenProvider jwt;
    @MockitoBean
    private SocialLoginService socialLogin;
    @MockitoBean
    private TokenService tokens;
    @MockitoBean
    private FamilyService familyService;
    @MockitoBean
    private com.ject.oogachaka.user.service.UserService userService;
    @MockitoBean
    private com.ject.oogachaka.user.service.UserProfileService userProfileService;

    // 인증 헤더 없이 배포 상태를 조회하면 JWT 검증 없이 200을 반환한다.
    @Test
    void deploymentHealthEndpointIsPublic() throws Exception {
        mvc.perform(get("/health")).andExpect(status().isOk());
        verifyNoInteractions(jwt);
    }

    // 인증 헤더 없이 인가 URL·소셜 로그인·갱신 API는 호출할 수 있어야 한다.
    // 로그아웃과 일반 보호 API는 같은 조건에서 UNAUTHORIZED(401)를 반환해야 한다.
    @Test
    void authorizeAndRefreshArePublicButLogoutAndOtherApiRequireAuthentication() throws Exception {
        when(socialLogin.authorize(AuthProvider.GOOGLE, "https://oogachaka.app")).thenReturn(new AuthorizationResponse("https://provider.example", "s".repeat(43)));
        mvc.perform(get("/api/v1/auth/google/authorize").header("Origin", "https://oogachaka.app"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.authorizationUrl").value("https://provider.example"))
            .andExpect(header().string("Access-Control-Allow-Origin", "https://oogachaka.app"))
            .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
            .andExpect(header().doesNotExist("Location"))
            .andExpect(header().doesNotExist("Set-Cookie"));
        when(tokens.refresh("TEST_ONLY_REFRESH")).thenReturn(new TokenResponse("Bearer", "TEST_ONLY_ACCESS", "TEST_ONLY_NEW", 1800, 1209600));
        mvc.perform(post("/api/v1/auth/social-login").contentType("application/json")
                .content("{\"provider\":\"GOOGLE\",\"code\":\"TEST_ONLY_CODE\",\"state\":\"" + "s".repeat(43) + "\"}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").contentType("application/json").content("{\"refreshToken\":\"TEST_ONLY_REFRESH\"}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/logout").contentType("application/json").content("{\"refreshToken\":\"TEST_ONLY_REFRESH\"}"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(get("/api/test/principal")).andExpect(status().isUnauthorized());
    }

    // 만료된 access 또는 잘못된 Authorization 헤더가 붙어도 공개 인증 API는 정상 처리되어야 한다.
    // 불필요한 JWT 검증 자체가 호출되지 않는지도 확인한다.
    @ParameterizedTest
    @ValueSource(strings = {"Bearer TEST_ONLY_EXPIRED", "malformed-header"})
    void publicAuthenticationApisIgnoreAccessHeaders(String authorization) throws Exception {
        when(jwt.validate("TEST_ONLY_EXPIRED", TokenType.ACCESS)).thenThrow(new BusinessException(ErrorCode.AUTH_TOKEN_EXPIRED));
        when(socialLogin.authorize(AuthProvider.GOOGLE, null)).thenReturn(new AuthorizationResponse("https://provider.example", "s".repeat(43)));
        when(tokens.refresh("TEST_ONLY_REFRESH")).thenReturn(new TokenResponse("Bearer", "TEST_ONLY_ACCESS", "TEST_ONLY_NEW", 1800, 1209600));

        mvc.perform(get("/api/v1/auth/google/authorize").header("Authorization", authorization))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/social-login").header("Authorization", authorization).contentType("application/json")
                .content("{\"provider\":\"GOOGLE\",\"code\":\"TEST_ONLY_CODE\",\"state\":\"" + "s".repeat(43) + "\"}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").header("Authorization", authorization).contentType("application/json")
                .content("{\"refreshToken\":\"TEST_ONLY_REFRESH\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.refreshToken").value("TEST_ONLY_NEW"));
        verifyNoInteractions(jwt);
    }

    // 인증된 요청의 Long 사용자 ID가 컨트롤러와 로그아웃에 전달되어야 한다.
    // 컨트롤러가 권한 거부 예외를 던지면 공통 응답의 FORBIDDEN(403)으로 처리되는지도 확인한다.
    @Test
    void longPrincipalAndDeniedResponseFollowContract() throws Exception {
        when(jwt.validate("TEST_ONLY_ACCESS", TokenType.ACCESS)).thenReturn(new JwtClaims(42L,
            "TEST_ONLY_JTI", TokenType.ACCESS, Instant.now(), Instant.now().plusSeconds(1800)));
        mvc.perform(get("/api/test/principal").header("Authorization", "Bearer TEST_ONLY_ACCESS")
                .header("Origin", "https://oogachaka.app"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(42))
            .andExpect(header().string("Access-Control-Allow-Origin", "https://oogachaka.app"))
            .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
            .andExpect(header().doesNotExist("Location"))
            .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer TEST_ONLY_ACCESS")
                .contentType("application/json").content("{\"refreshToken\":\"TEST_ONLY_REFRESH\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));
        org.mockito.Mockito.verify(tokens).logout(42L, "TEST_ONLY_REFRESH");
        mvc.perform(get("/api/test/denied").header("Authorization", "Bearer TEST_ONLY_ACCESS"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // 공식 웹이 빠진 명시적 목록에서도 공식 웹만 credentials를 허용하고 기존 로컬·Capacitor·설정 출처 정책은 유지한다.
    @ParameterizedTest
    @ValueSource(strings = {"https://oogachaka.app", "http://localhost:5173", "capacitor://localhost", "http://localhost", "https://localhost", "https://configured.example"})
    void allowedCorsPreflightDoesNotNeedJwt(String origin) throws Exception {
        mvc.perform(options("/api/v1/auth/logout").header("Origin", origin)
                .with(request -> {
                    request.setServerName("backend.example");
                    return request;
                })
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,accept"))
            .andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", origin))
            .andExpect(header().string("Access-Control-Allow-Methods", "GET,POST,PUT,PATCH,DELETE,OPTIONS"))
            .andExpect(header().string("Access-Control-Allow-Headers", "authorization, content-type, accept"))
            .andExpect(header().string("Access-Control-Max-Age", "3600"))
            .andExpect("https://oogachaka.app".equals(origin)
                ? header().string("Access-Control-Allow-Credentials", "true")
                : header().doesNotExist("Access-Control-Allow-Credentials"));
        verifyNoInteractions(jwt, socialLogin, tokens);
    }

    // 허용 출처여도 보호 API의 인증은 생략하지 않고 기존 401 JSON을 CORS 헤더와 함께 반환한다.
    @Test
    void allowedOriginStillRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/test/principal").header("Origin", "https://oogachaka.app"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
            .andExpect(header().string("Access-Control-Allow-Origin", "https://oogachaka.app"))
            .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
            .andExpect(header().doesNotExist("Location"));
    }

    // HTTP·다른 포트·하위 도메인·유사 접미사는 등록한 HTTPS origin과 다르므로 사전 요청과 실제 API를 거절한다.
    @ParameterizedTest
    @ValueSource(strings = {"http://oogachaka.app", "https://oogachaka.app:444", "https://test.oogachaka.app", "https://oogachaka.app.evil.example"})
    void unregisteredOriginsCannotAccessApi(String origin) throws Exception {
        mvc.perform(options("/api/v1/auth/social-login").header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mvc.perform(get("/api/v1/auth/google/authorize").header("Origin", origin))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        verifyNoInteractions(jwt, socialLogin);
    }

    // 구매 재시도 헤더를 포함한 사전 요청도 허용 출처에서는 JWT 없이 통과해야 한다.
    @Test
    void idempotencyKeyPreflightIsAllowed() throws Exception {
        mvc.perform(options("/api/v1/market/items/1/purchases").header("Origin", "https://configured.example")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,idempotency-key"))
            .andExpect(status().isOk())
            .andExpect(header().string("Access-Control-Allow-Origin", "https://configured.example"))
            .andExpect(header().string("Access-Control-Allow-Headers",
                org.hamcrest.Matchers.containsStringIgnoringCase("Idempotency-Key")));
    }

    // 웹 origin 추가가 기존 메서드·헤더 허용 범위를 넓히지 않아야 한다.
    @Test
    void unsupportedPreflightMethodAndHeaderRemainRejected() throws Exception {
        mvc.perform(options("/api/v1/auth/social-login").header("Origin", "https://oogachaka.app")
                .header("Access-Control-Request-Method", "TRACE"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mvc.perform(options("/api/v1/auth/social-login").header("Origin", "https://oogachaka.app")
                .header("Access-Control-Request-Method", "POST").header("Access-Control-Request-Headers", "x-custom-header"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    // 헤더가 없거나 만료된 access가 있어도 자녀 입장은 JWT 검증 없이 성공한다.
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "Bearer TEST_ONLY_EXPIRED")
    void 자녀_입장은_JWT_검증을_건너뛴다(String authorization) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        when(jwt.validate("TEST_ONLY_EXPIRED", TokenType.ACCESS)).thenThrow(new BusinessException(ErrorCode.AUTH_TOKEN_EXPIRED));
        when(familyService.joinAsChild("K7MP2Q")).thenReturn(new ChildJoinResult(43L, false));

        mvc.perform(post("/api/v1/families/join").headers(headers).contentType("application/json")
                .content("{\"inviteCode\":\"K7MP2Q\"}"))
            .andExpect(status().isOk());
        verifyNoInteractions(jwt);
    }

    // 인증 헤더 없이 초대코드를 재발급하면 401 UNAUTHORIZED로 거절한다.
    @Test
    void 초대코드_재발급은_인증이_필요하다() throws Exception {
        mvc.perform(post("/api/v1/families/me/invite-code"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(familyService);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CorsProperties.class)
    static class PropertiesConfig {
    }

    @RestController
    static class ProbeController {
        @GetMapping("/api/test/principal")
        ApiResponse<Long> principal(@AuthenticationPrincipal Long userId) {
            return ApiResponse.success(userId);
        }

        @GetMapping("/api/test/denied")
        ApiResponse<Void> denied() {
            throw new AccessDeniedException("TEST_ONLY_DENIED");
        }
    }
}
