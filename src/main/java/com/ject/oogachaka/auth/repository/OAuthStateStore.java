package com.ject.oogachaka.auth.repository;

import com.ject.oogachaka.auth.enums.AuthProvider;
import com.ject.oogachaka.global.config.OAuthProperties;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * OAuth 로그인 시도의 state를 Redis에 저장하고 한 번만 꺼내 쓰게 한다.
 * 저장값은 "제공자:PKCE verifier:선택한 콜백 URI"다. PKCE를 쓰지 않는 네이버는 verifier가 빈 문자열이다.
 */
@Repository
@RequiredArgsConstructor
public class OAuthStateStore {

    private final StringRedisTemplate redis;
    private final OAuthProperties properties;

    public void save(String state, AuthProvider provider, String verifier, URI redirectUri) {
        redis.opsForValue().set(AuthRedisKeys.state(state), provider.name() + ":" + verifier + ":" + redirectUri,
            properties.getStateTtl());
    }

    // 프런트가 콜백 state를 자기 로그인 시도와 맞춰 보는 검증은 별도로 필요하다.
    public LoginState consume(String state, AuthProvider provider) {
        // GETDEL(Redis 6.2+)로 읽기와 삭제를 한 번에 해 같은 state를 두 요청이 쓰지 못하게 한다.
        String value = redis.opsForValue().getAndDelete(AuthRedisKeys.state(state));
        // 다른 제공자로 발급받은 state로 로그인하지 못하게 발급 때의 제공자와 비교한다.
        String prefix = provider.name() + ":";
        if (value == null || !value.startsWith(prefix)) {
            throw new BusinessException(ErrorCode.AUTH_SOCIAL_LOGIN_FAILED);
        }
        String[] parts = value.substring(prefix.length()).split(":", 2);
        // 배포 전에 발급한 5분짜리 state는 당시 사용하던 제공자 설정 경로로 교환한다.
        URI redirectUri = parts.length == 2 ? URI.create(parts[1]) : properties.getProvider(provider).getRedirectUri();
        return new LoginState(parts[0], redirectUri);
    }

    public record LoginState(String verifier, URI redirectUri) {
        @Override
        public String toString() {
            return "LoginState[REDACTED]";
        }
    }
}
