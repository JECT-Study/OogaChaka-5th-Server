package com.ject.oogachaka.user.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.auth.enums.TokenType;
import com.ject.oogachaka.auth.security.JsonSecurityHandler;
import com.ject.oogachaka.auth.token.JwtClaims;
import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.global.config.CorsProperties;
import com.ject.oogachaka.global.config.SecurityConfig;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.dto.UserPushPreferenceRequest;
import com.ject.oogachaka.user.dto.UserPushPreferenceResponse;
import com.ject.oogachaka.user.service.UserService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 실제 MVC·Security로 푸시 설정의 인증·본인 한정·입력·응답 계약을 검증한다. JWT와 업무 서비스는 목 객체다. */
@WebMvcTest(controllers = UserPushPreferenceController.class)
@Import({SecurityConfig.class, JsonSecurityHandler.class, GlobalExceptionHandler.class,
    UserPushPreferenceController.class, UserPushPreferenceControllerTest.PropertiesConfig.class})
class UserPushPreferenceControllerTest {

    private static final String PATH = "/api/v1/users/me/push-preference";
    private static final String ACCESS = "Bearer TEST_ONLY_ACCESS";

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private JwtTokenProvider jwt;
    @MockitoBean
    private UserService service;

    // GET/PUT는 요청에 타인 ID가 있어도 인증 사용자만 대상으로 하고 저장한 enabled를 공통 응답으로 반환한다.
    @Test
    void 조회와_변경은_인증된_본인_계정만_사용한다() throws Exception {
        authenticate();
        when(service.getPushPreference(7L)).thenReturn(new UserPushPreferenceResponse(true));
        when(service.updatePushPreference(7L, new UserPushPreferenceRequest(false)))
            .thenReturn(new UserPushPreferenceResponse(false));

        mvc.perform(get(PATH).header("Authorization", ACCESS))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.enabled").value(true));
        mvc.perform(put(PATH).queryParam("userId", "99").header("Authorization", ACCESS)
                .contentType("application/json").content("{\"enabled\":false,\"userId\":99}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.enabled").value(false));

        verify(service).getPushPreference(7L);
        verify(service).updatePushPreference(7L, new UserPushPreferenceRequest(false));
    }

    // 무인증 GET과 PUT는 업무 서비스를 호출하기 전에 401 UNAUTHORIZED로 거절한다.
    @Test
    void 조회와_변경_모두_인증이_필요하다() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(put(PATH).contentType("application/json").content("{\"enabled\":false}"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(service);
    }

    // enabled 누락·null·해석 불가와 잘못된 JSON·빈 본문은 저장 전에 400 INVALID_REQUEST로 거절한다.
    @Test
    void 필수_수신_설정이_없는_요청은_저장하지_않는다() throws Exception {
        authenticate();
        for (String body : List.of("{}", "{\"enabled\":null}", "{\"enabled\":\"invalid\"}", "{", "")) {
            mvc.perform(put(PATH).header("Authorization", ACCESS).contentType("application/json").content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        verify(service, never()).updatePushPreference(anyLong(), any());
    }

    // 삭제되었거나 중지된 인증 계정은 업무 조회·변경 전에 AUTH_TOKEN_INVALID 401로 거부한다.
    @Test
    void 이용할_수_없는_계정은_인증_경계에서_거부한다() throws Exception {
        authenticate();
        doThrow(new BusinessException(ErrorCode.AUTH_TOKEN_INVALID)).when(service).requireAvailable(7L);
        mvc.perform(get(PATH).header("Authorization", ACCESS))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_TOKEN_INVALID"));
        mvc.perform(put(PATH).header("Authorization", ACCESS).contentType("application/json").content("{\"enabled\":false}"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_TOKEN_INVALID"));
    }

    private void authenticate() {
        when(jwt.validate("TEST_ONLY_ACCESS", TokenType.ACCESS)).thenReturn(new JwtClaims(7L,
            "TEST_ONLY_JTI", TokenType.ACCESS, Instant.now(), Instant.now().plusSeconds(1800)));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CorsProperties.class)
    static class PropertiesConfig {
    }
}
