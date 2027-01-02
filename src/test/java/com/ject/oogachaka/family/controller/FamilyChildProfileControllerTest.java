package com.ject.oogachaka.family.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.auth.enums.TokenType;
import com.ject.oogachaka.auth.security.JsonSecurityHandler;
import com.ject.oogachaka.auth.service.TokenService;
import com.ject.oogachaka.auth.token.JwtClaims;
import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.family.dto.ChildProfileUpdateRequest;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.config.CorsProperties;
import com.ject.oogachaka.global.config.SecurityConfig;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.ApiResponseStatusAdvice;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.controller.UserController;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.service.UserProfileService;
import com.ject.oogachaka.user.service.UserService;
import com.ject.oogachaka.user.service.UserWithdrawalService;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 실제 Security·Jackson·검증·공통 응답을 확인한다. DB 권한과 롤백은 목 업무 서비스로 검증하지 않는다. */
@WebMvcTest(controllers = {FamilyController.class, UserController.class})
@Import({SecurityConfig.class, JsonSecurityHandler.class, GlobalExceptionHandler.class, ApiResponseStatusAdvice.class,
    FamilyController.class, UserController.class, FamilyChildProfileControllerTest.PropertiesConfig.class})
class FamilyChildProfileControllerTest {
    private static final String CHILD = "/api/v1/families/me/children/8";
    @Autowired private MockMvc mvc;
    @MockitoBean private FamilyService families;
    @MockitoBean private TokenService tokens;
    @MockitoBean private UserProfileService profiles;
    @MockitoBean private UserWithdrawalService withdrawal;
    @MockitoBean private UserService users;
    @MockitoBean private JwtTokenProvider jwt;

    // 생략 필드는 서비스에 null로 전달하여 기존 값을 유지하고 자녀 사용자 ID를 경로에서 받는다.
    @Test
    void 닉네임만_변경하는_요청에서_사진을_생략할_수_있다() throws Exception {
        authenticate();
        when(profiles.updateChildProfile(eq(7L), eq(8L), any(), isNull()))
            .thenReturn(new UserProfileResponse(8L, "새차카", "https://example.com/old.png", FamilyRole.CHILD));
        mvc.perform(patch(CHILD).header("Authorization", "Bearer TEST_ACCESS")
                .contentType("application/json").content("{\"nickname\":\"새차카\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.nickname").value("새차카"))
            .andExpect(jsonPath("$.data.profileImageUrl").value("https://example.com/old.png"));
        var request = ArgumentCaptor.forClass(ChildProfileUpdateRequest.class);
        verify(profiles).updateChildProfile(eq(7L), eq(8L), request.capture(), isNull());
        org.assertj.core.api.Assertions.assertThat(request.getValue().getProfileImageUrl()).isNull();
    }

    // 명시한 null과 전각 공백을 포함한 공란은 생략과 구분해 서비스 호출 전에 400으로 거부한다. 사진 삭제로 해석하지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {"{\"nickname\":null}", "{\"nickname\":\"\"}", "{\"nickname\":\" \"}",
        "{\"nickname\":\"\u3000\"}", "{\"nickname\":\"\u00a0\"}",
        "{\"profileImageUrl\":null}", "{\"profileImageUrl\":\"\"}", "{\"profileImageUrl\":\" \"}"})
    void 자녀_프로필의_null과_공란을_거부한다(String body) throws Exception {
        authenticate();
        mvc.perform(patch(CHILD).header("Authorization", "Bearer TEST_ACCESS")
                .contentType("application/json").content(body))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(profiles);
    }

    // 빈 객체는 부분 변경 필드를 만들지 않고 서비스에 두 생략값을 전달한다.
    @Test
    void 빈_객체는_두_필드를_생략한_요청이다() throws Exception {
        authenticate();
        when(profiles.updateChildProfile(eq(7L), eq(8L), any(), isNull()))
            .thenReturn(new UserProfileResponse(8L, "차카", "https://example.com/old.png", FamilyRole.CHILD));
        mvc.perform(patch(CHILD).header("Authorization", "Bearer TEST_ACCESS")
                .contentType("application/json").content("{}"))
            .andExpect(status().isOk());
        var request = ArgumentCaptor.forClass(ChildProfileUpdateRequest.class);
        verify(profiles).updateChildProfile(eq(7L), eq(8L), request.capture(), isNull());
        org.assertj.core.api.Assertions.assertThat(request.getValue().getNickname()).isNull();
        org.assertj.core.api.Assertions.assertThat(request.getValue().getProfileImageUrl()).isNull();
    }

    // 30 UTF-16 단위까지 허용하며 이를 넘는 한글·이모지 닉네임은 저장 전에 거부한다.
    @Test
    void 닉네임_길이_경계를_UTF16_단위로_검증한다() throws Exception {
        authenticate();
        for (String nickname : java.util.List.of("가".repeat(31), "😀".repeat(16))) {
            mvc.perform(patch(CHILD).header("Authorization", "Bearer TEST_ACCESS")
                    .contentType("application/json").content("{\"nickname\":\"" + nickname + "\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        verifyNoInteractions(profiles);
    }

    // 파일 호출에서도 명시한 null 닉네임은 부분 변경 생략으로 통과시키지 않는다.
    @Test
    void multipart에서도_null_닉네임을_거부한다() throws Exception {
        authenticate();
        var request = new MockMultipartFile("request", "", "application/json", "{\"nickname\":null}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var file = new MockMultipartFile("file", "child.png", "image/png", new byte[]{1});
        mvc.perform(multipart(HttpMethod.PATCH, CHILD).file(request).file(file).header("Authorization", "Bearer TEST_ACCESS"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(profiles);
    }

    // 탈퇴는 본문 없이 인증된 본인 ID만 전달하고 data=null인 성공을 반환한다.
    @Test
    void 본인_탈퇴는_인증_ID로_호출하고_성공_계약을_반환한다() throws Exception {
        authenticate();
        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer TEST_ACCESS"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
        verify(withdrawal).withdraw(7L);
    }

    // 비활성 업무 오류는 공통 JSON의 503과 구별 가능한 코드·재시도 안내·null data로 응답한다.
    @Test
    void 비활성_탈퇴의_503_응답_계약을_유지한다() throws Exception {
        authenticate();
        doThrow(new BusinessException(ErrorCode.ACCOUNT_WITHDRAWAL_UNAVAILABLE)).when(withdrawal).withdraw(7L);
        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer TEST_ACCESS"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("ACCOUNT_WITHDRAWAL_UNAVAILABLE"))
            .andExpect(jsonPath("$.message").value(ErrorCode.ACCOUNT_WITHDRAWAL_UNAVAILABLE.getMessage()))
            .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
    }

    // 탈퇴한 계정의 기존 access는 프로필 변경과 재탈퇴 모두에서 컨트롤러 진입 전에 401이다.
    @Test
    void 중지된_인증으로는_수정과_재탈퇴를_할_수_없다() throws Exception {
        authenticate();
        doThrow(new BusinessException(ErrorCode.AUTH_TOKEN_INVALID)).when(users).requireAvailable(7L);
        mvc.perform(patch(CHILD).header("Authorization", "Bearer TEST_ACCESS")
                .contentType("application/json").content("{\"nickname\":\"새차카\"}"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_TOKEN_INVALID"));
        mvc.perform(delete("/api/v1/users/me").header("Authorization", "Bearer TEST_ACCESS"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(profiles, withdrawal);
    }

    // 인증 누락은 자녀 수정과 탈퇴에서 모두 공통 401이며 업무 처리를 실행하지 않는다.
    @Test
    void 미인증_요청을_차단한다() throws Exception {
        mvc.perform(delete("/api/v1/users/me")).andExpect(status().isUnauthorized());
        mvc.perform(patch(CHILD).contentType("application/json").content("{}"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(profiles, withdrawal);
    }

    private void authenticate() {
        when(jwt.validate("TEST_ACCESS", TokenType.ACCESS)).thenReturn(new JwtClaims(7L, "TEST_JTI", TokenType.ACCESS,
            Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z")));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CorsProperties.class)
    static class PropertiesConfig {
    }
}
