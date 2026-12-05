package com.ject.oogachaka.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.auth.enums.AuthProvider;
import com.ject.oogachaka.global.config.OAuthProperties;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** Redis는 목 객체다. state 형식 변경의 URI 보존·이전 형식 호환과 제공자 경계를 검사한다. */
class OAuthStateStoreTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final OAuthProperties properties = mock(OAuthProperties.class);
    private final OAuthStateStore store = new OAuthStateStore(redis, properties);

    // URI에 콜론·쿼리가 포함돼도 처음 두 구분자만 해석하고 verifier와 선택한 URI를 보존한다.
    @Test
    void selectedCallbackSurvivesStateParsing() {
        when(redis.opsForValue()).thenReturn(values);
        URI callback = URI.create("https://configured.example:8443/callback?next=https://app.example/home");
        when(values.getAndDelete(AuthRedisKeys.state("TEST_ONLY_STATE")))
            .thenReturn("GOOGLE:TEST_ONLY_VERIFIER:" + callback);

        OAuthStateStore.LoginState state = store.consume("TEST_ONLY_STATE", AuthProvider.GOOGLE);
        assertThat(state.verifier()).isEqualTo("TEST_ONLY_VERIFIER");
        assertThat(state.redirectUri()).isEqualTo(callback);
        assertThat(state.toString()).doesNotContain("TEST_ONLY_VERIFIER");
    }

    // 배포 전 발급한 state는 Google·Kakao verifier 또는 Naver의 빈 verifier와 기존 설정 콜백을 사용한다.
    @ParameterizedTest
    @EnumSource(AuthProvider.class)
    void existingStateFormatUsesConfiguredCallback(AuthProvider provider) {
        when(redis.opsForValue()).thenReturn(values);
        String verifier = provider == AuthProvider.NAVER ? "" : "TEST_ONLY_VERIFIER";
        URI callback = URI.create("http://localhost:5173/auth/callback/" + provider.name().toLowerCase(java.util.Locale.ROOT));
        when(properties.getProvider(provider)).thenReturn(new OAuthProperties.Provider(
            "TEST_ONLY_CLIENT", "", callback, null, null, null, List.of()));
        when(values.getAndDelete(AuthRedisKeys.state("TEST_ONLY_STATE"))).thenReturn(provider + ":" + verifier);

        OAuthStateStore.LoginState state = store.consume("TEST_ONLY_STATE", provider);
        assertThat(state.verifier()).isEqualTo(verifier);
        assertThat(state.redirectUri()).isEqualTo(callback);
    }

    // callback을 저장하는 새 형식도 다른 제공자의 state를 로그인에 사용할 수 없어야 한다.
    @Test
    void stateRemainsBoundToProvider() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.getAndDelete(AuthRedisKeys.state("TEST_ONLY_STATE")))
            .thenReturn("GOOGLE:TEST_ONLY_VERIFIER:https://oogachaka.app/auth/callback/google");

        assertThatThrownBy(() -> store.consume("TEST_ONLY_STATE", AuthProvider.KAKAO))
            .isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.AUTH_SOCIAL_LOGIN_FAILED));
    }
}
