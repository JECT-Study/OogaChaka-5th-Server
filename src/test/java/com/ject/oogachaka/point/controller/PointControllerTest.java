package com.ject.oogachaka.point.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.ApiResponseStatusAdvice;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.point.dto.PointBalanceResponse;
import com.ject.oogachaka.point.dto.PointHistoryItemResponse;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import com.ject.oogachaka.point.service.PointService;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 포인트 API가 인증 사용자와 조회 조건을 서비스에 전달하고 공통 응답으로 감싸는지 검증한다. */
@ExtendWith(MockitoExtension.class)
class PointControllerTest {

    @Mock
    private PointService pointService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PointController(pointService))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseStatusAdvice())
            .build();
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(3L, null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // 잔액 조회는 인증 사용자 ID로 조회한 값을 200 SUCCESS로 반환한다.
    @Test
    void 잔액을_조회하면_200을_반환한다() throws Exception {
        when(pointService.getBalance(3L)).thenReturn(new PointBalanceResponse(800));

        mvc.perform(get("/api/v1/points/me"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.balance").value(800));
    }

    // 이력 조회는 쿼리를 그대로 전달하고 잔액과 항목을 반환한다.
    @Test
    void 이력을_조회하면_잔액과_항목을_반환한다() throws Exception {
        when(pointService.getHistory(3L, 0, 20, "EARN", "2026-10-01T00:00:00Z", null)).thenReturn(
            new PointHistoryResponse(800, List.of(new PointHistoryItemResponse(
                9L, 100, "TASK_REWARD", "MISSION", 4L, 800, OffsetDateTime.parse("2026-10-29T13:35:00Z"))),
                0, 20, 1));

        mvc.perform(get("/api/v1/points/me/history")
                .param("page", "0").param("size", "20").param("type", "EARN").param("from", "2026-10-01T00:00:00Z"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.balance").value(800))
            .andExpect(jsonPath("$.data.items[0].reason").value("TASK_REWARD"))
            .andExpect(jsonPath("$.data.items[0].referenceType").value("MISSION"))
            .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    // 서비스가 조건 오류를 던지면 400 INVALID_QUERY_PARAMETER로 응답한다.
    @Test
    void 잘못된_조건은_400을_반환한다() throws Exception {
        when(pointService.getHistory(3L, null, 200, null, null, null))
            .thenThrow(new BusinessException(ErrorCode.INVALID_QUERY_PARAMETER));

        mvc.perform(get("/api/v1/points/me/history").param("size", "200"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_QUERY_PARAMETER"));
    }

    // 부모가 호출해 서비스가 권한 없음을 던지면 403이다.
    @Test
    void 권한이_없으면_403을_반환한다() throws Exception {
        when(pointService.getBalance(3L)).thenThrow(new BusinessException(ErrorCode.FORBIDDEN));

        mvc.perform(get("/api/v1/points/me"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
