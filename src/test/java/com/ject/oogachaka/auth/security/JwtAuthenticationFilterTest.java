package com.ject.oogachaka.auth.security;

import static com.ject.oogachaka.global.crypto.TestCryptoKeys.dummyKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.global.config.JwtProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** 실제 JWT 검증기와 필터로 잘못된 인증 헤더의 차단을 검증한다. */
class JwtAuthenticationFilterTest {

    private final JwtTokenProvider jwt = new JwtTokenProvider(
        new JwtProperties(dummyKey(4), Duration.ofMinutes(30), Duration.ofDays(14)),
        Clock.fixed(Instant.parse("2026-11-01T00:00:00Z"), ZoneOffset.UTC));
    private final com.ject.oogachaka.user.service.UserService users = org.mockito.Mockito.mock(com.ject.oogachaka.user.service.UserService.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, new JsonSecurityHandler(JsonMapper.builder().build()), users);

    // 서명과 만료가 정상인 기존 access라도 사용자가 중지됐으면 모든 기기에서 컨트롤러 진입 전에 거부한다.
    @Test
    void 탈퇴한_사용자의_기존_access를_즉시_거부한다() throws Exception {
        org.mockito.Mockito.doThrow(new com.ject.oogachaka.global.exception.BusinessException(
            com.ject.oogachaka.global.response.code.ErrorCode.AUTH_TOKEN_INVALID)).when(users).requireAvailable(42L);
        for (int device = 0; device < 2; device++) {
            var request = new MockHttpServletRequest("GET", "/api/v1/users/me");
            request.addHeader("Authorization", "Bearer " + jwt.issuePair(42L).access().value());
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, (incoming, outgoing) -> {
                throw new AssertionError("탈퇴한 계정이 인증을 통과했습니다.");
            });
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getContentAsString()).contains("AUTH_TOKEN_INVALID");
        }
    }

    // 보호 API에 Bearer 형식이 아닌 Authorization 헤더가 오면 다음 필터로 넘기지 않고 AUTH_TOKEN_INVALID(401)로 거부한다.
    @Test
    void malformedHeaderOnProtectedApiIsRejected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test/principal");
        request.addHeader("Authorization", "malformed-header");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (incoming, outgoing) -> {
            throw new AssertionError("잘못된 헤더가 체인을 통과했습니다.");
        });
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("AUTH_TOKEN_INVALID");
    }
}
