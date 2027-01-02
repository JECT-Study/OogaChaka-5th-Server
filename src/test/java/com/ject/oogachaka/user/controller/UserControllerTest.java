package com.ject.oogachaka.user.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.dto.UserProfileUpdateRequest;
import com.ject.oogachaka.user.service.UserProfileService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 프로필 서비스는 목 객체로 대체하고, standalone MockMvc로 JSON 응답과 입력 검증, 인증 사용자 ID 전달을 확인한다. */
@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock
    private UserProfileService service;

    @Mock
    private com.ject.oogachaka.user.service.UserWithdrawalService withdrawal;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new UserController(service, withdrawal))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setControllerAdvice(new GlobalExceptionHandler()).build();
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(7L, null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // 가족이 없는 사용자의 프로필을 조회하면 사용자 ID, 닉네임, 이미지 URL과 값이 null인 familyRole 키를 반환한다.
    @Test
    void 가족이_없는_사용자의_조회_응답에_null인_역할을_포함한다() throws Exception {
        String imageUrl = "https://example.com/cloud.png";
        when(service.getMyProfile(7L)).thenReturn(new UserProfileResponse(7L, "구름", imageUrl, null));

        mvc.perform(get("/api/v1/users/me"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.userId").value(7))
            .andExpect(jsonPath("$.data.nickname").value("구름"))
            .andExpect(jsonPath("$.data.profileImageUrl").value(imageUrl))
            .andExpect(jsonPath("$.data.familyRole").hasJsonPath())
            .andExpect(jsonPath("$.data.familyRole").value(nullValue()));
    }

    // 닉네임이나 이미지 URL이 공백뿐이거나 각각 30자, 2048자를 초과하면 서비스 호출 전에 400 INVALID_REQUEST를 반환한다.
    @Test
    void 공백이나_길이_제한을_위반한_수정_요청을_거절한다() throws Exception {
        for (String body : List.of(
            "{\"nickname\":\" \"}", "{\"nickname\":\"%s\"}".formatted("가".repeat(31)),
            "{\"profileImageUrl\":\" \"}", "{\"profileImageUrl\":\"%s\"}".formatted("a".repeat(2049)))) {
            mvc.perform(patch("/api/v1/users/me").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        verifyNoInteractions(service);
    }

    // 닉네임을 생략하고 이미지 URL만 보내면 인증된 사용자 ID와 부분 수정 요청을 서비스에 전달한다.
    @Test
    void 인증_사용자_ID로_프로필_수정을_요청한다() throws Exception {
        mvc.perform(patch("/api/v1/users/me").contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileImageUrl\":\"https://example.com/sea.png\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));

        verify(service).updateMyProfile(7L, new UserProfileUpdateRequest(null, "https://example.com/sea.png"));
    }
}
