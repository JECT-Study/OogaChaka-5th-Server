package com.ject.oogachaka.market.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ject.oogachaka.global.exception.GlobalExceptionHandler;
import com.ject.oogachaka.global.response.ApiResponseStatusAdvice;
import com.ject.oogachaka.global.response.PageResponse;
import com.ject.oogachaka.market.dto.MarketItemResponse;
import com.ject.oogachaka.market.dto.MarketPurchaseResponse;
import com.ject.oogachaka.market.service.MarketService;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 마켓 API의 201 Location, 판매 중지 204, 구매 201을 검증한다. 서비스는 목 객체다. */
@ExtendWith(MockitoExtension.class)
class MarketControllerTest {

    @Mock
    private MarketService marketService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new MarketController(marketService))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setControllerAdvice(new GlobalExceptionHandler(), new ApiResponseStatusAdvice())
            .build();
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(1L, null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 등록하면_201과_Location을_반환한다() throws Exception {
        byte[] request = "{\"name\":\"떡볶이\",\"price\":500}".getBytes();
        byte[] image = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
        when(marketService.create(eq(1L), any(), any(), eq("image/jpeg"))).thenReturn(item());

        mvc.perform(multipart("/api/v1/market/items")
                .file(new MockMultipartFile("request", "", "application/json", request))
                .file(new MockMultipartFile("image", "a.jpg", "image/jpeg", image)))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", "/api/v1/market/items/301"))
            .andExpect(jsonPath("$.code").value("CREATED"))
            .andExpect(jsonPath("$.data.itemId").value(301));
    }

    @Test
    void 이미지만_바꾸면_요청_본문_없이_수정한다() throws Exception {
        byte[] image = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
        when(marketService.update(eq(1L), eq(301L), isNull(), any(), eq("image/jpeg"))).thenReturn(item());

        mvc.perform(multipart("/api/v1/market/items/301")
                .file(new MockMultipartFile("image", "a.jpg", "image/jpeg", image))
                .with(request -> {
                    request.setMethod("PATCH");
                    return request;
                }))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.itemId").value(301));
    }

    @Test
    void 판매_중지는_204이고_구매는_201이다() throws Exception {
        mvc.perform(delete("/api/v1/market/items/301"))
            .andExpect(status().isNoContent());

        when(marketService.purchase(1L, 301L, 500L, "11111111-1111-1111-1111-111111111111")).thenReturn(
            new MarketPurchaseResponse(701L, 301L, "떡볶이", "/api/v1/images/market-orders/701", 500, 100,
                "PENDING", "멋져", OffsetDateTime.parse("2026-10-29T13:40:00Z"), null));
        mvc.perform(post("/api/v1/market/items/301/purchases")
                .header("Idempotency-Key", "11111111-1111-1111-1111-111111111111")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedPrice\":500}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.status").value("PENDING"))
            .andExpect(jsonPath("$.data.remainingPoints").value(100));
    }

    @Test
    void 파트_읽기_실패는_JSON과_이미지를_구분한다() throws Exception {
        mvc.perform(multipart("/api/v1/market/items")
                .file(new UnreadablePart("request", "application/json"))
                .file(new MockMultipartFile("image", "a.jpg", "image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8})))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_PRODUCT_REQUEST"));

        mvc.perform(multipart("/api/v1/market/items")
                .file(new MockMultipartFile("request", "", "application/json", "{\"name\":\"떡볶이\"}".getBytes()))
                .file(new UnreadablePart("image", "image/jpeg")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
    }

    @Test
    void 빈_구매_목록은_200이다() throws Exception {
        when(marketService.listOrders(1L, null, null, null)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0));

        mvc.perform(get("/api/v1/market/orders"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items").isEmpty());
    }

    private static final class UnreadablePart extends MockMultipartFile {
        private UnreadablePart(String name, String contentType) {
            super(name, "part", contentType, new byte[] {1});
        }

        @Override
        public byte[] getBytes() throws IOException {
            throw new IOException("read failed");
        }
    }

    private static MarketItemResponse item() {
        return new MarketItemResponse(301L, "떡볶이", null, "/api/v1/images/market-items/301", 500, null, true,
            OffsetDateTime.parse("2026-10-29T13:00:00Z"), OffsetDateTime.parse("2026-10-29T13:00:00Z"));
    }
}
