package com.ject.oogachaka.mission.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.ApiResponseStatusAdvice;
import com.ject.oogachaka.mission.dto.MissionCreateRequest;
import com.ject.oogachaka.mission.dto.MissionResponse;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.service.MissionService;
import java.time.LocalDate;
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

/** 미션 API의 인증 사용자·요청 바인딩, 경로 선택과 HTTP 응답을 검증한다. 서비스와 그 뒤의 DB 접근은 서비스 목으로 대체한다. */
@ExtendWith(MockitoExtension.class)
class MissionControllerTest {

    private static final String MISSIONS = "/api/v1/missions";
    private static final LocalDate DATE = LocalDate.of(2026, 11, 22);

    @Mock
    private MissionService service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new MissionController(service))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseStatusAdvice()).build();
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(7L, null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // 인증 사용자의 생성 요청을 서비스에 전달하고 201 CREATED와 yyyy-MM-dd 형식의 날짜로 응답한다.
    @Test
    void 생성하면_인증_사용자의_미션을_201로_반환한다() throws Exception {
        MissionCreateRequest request = new MissionCreateRequest("책 읽기", null, DATE, 30L);
        when(service.createMission(7L, request))
            .thenReturn(new MissionResponse(10L, "책 읽기", 30L, MissionStatus.TODO, DATE, DATE));

        mvc.perform(post(MISSIONS).contentType(MediaType.APPLICATION_JSON).content(createBody("책 읽기", 30)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.code").value("CREATED"))
            .andExpect(jsonPath("$.data.startDate").value("2026-11-22"));
    }

    // 제목이 64자를 넘거나 보상 포인트가 음수면 생성 서비스에 전달하기 전에 400 INVALID_REQUEST를 반환한다.
    @Test
    void 잘못된_제목이나_포인트는_400을_반환한다() throws Exception {
        for (String body : List.of(createBody("책".repeat(65), 30), createBody("책 읽기", -1))) {
            mvc.perform(post(MISSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        verifyNoInteractions(service);
    }

    // 날짜별 목록과 요약에 날짜가 누락되면 서버 날짜로 대체하지 않고 400 INVALID_REQUEST를 반환한다.
    @Test
    void 날짜가_필수인_목록과_요약은_누락을_거절한다() throws Exception {
        for (String path : List.of(MISSIONS, MISSIONS + "/summary")) {
            mvc.perform(get(path)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        verifyNoInteractions(service);
    }

    // 목록·요약과 두 요청 목록은 각각의 조회로 연결되고 클라이언트 날짜는 LocalDate, 선택 날짜 누락은 null로 전달된다.
    @Test
    void 이름이_있는_조회_경로와_날짜를_구분한다() throws Exception {
        mvc.perform(get(MISSIONS).param("date", "2026-11-22")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/summary").param("date", "2026-11-22")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/registration-requests")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/registration-requests").param("date", "2026-11-22")).andExpect(status().isOk());
        mvc.perform(get(MISSIONS + "/completion-requests")).andExpect(status().isOk());

        verify(service).listMissions(7L, DATE);
        verify(service).getMissionSummary(7L, DATE);
        verify(service).listRegistrationRequests(7L, null);
        verify(service).listRegistrationRequests(7L, DATE);
        verify(service).listCompletionRequests(7L);
    }

    private String createBody(String title, long rewardPoint) {
        return """
            {"title":"%s","endDate":"2026-11-22","rewardPoint":%d}
            """.formatted(title, rewardPoint);
    }
}
