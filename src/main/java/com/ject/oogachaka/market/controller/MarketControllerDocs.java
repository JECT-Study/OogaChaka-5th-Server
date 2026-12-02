package com.ject.oogachaka.market.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.PageResponse;
import com.ject.oogachaka.market.dto.MarketFulfillResponse;
import com.ject.oogachaka.market.dto.MarketItemResponse;
import com.ject.oogachaka.market.dto.MarketOrderResponse;
import com.ject.oogachaka.market.dto.MarketPurchaseRequest;
import com.ject.oogachaka.market.dto.MarketPurchaseResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

/** MarketController의 Swagger 문서. */
@Tag(name = "마켓", description = "가족 보상 상품 등록·구매·지급")
public interface MarketControllerDocs {

    @Operation(summary = "보상 상품 등록",
        description = "부모가 multipart request(JSON)와 image로 상품을 등록한다. 판매 중 상품은 가족당 12개까지다. "
            + "201 Location은 /api/v1/market/items/{id}다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ResponseEntity<ApiResponse<MarketItemResponse>> create(@Parameter(hidden = true) Long userId, MultipartFile request,
                                                            MultipartFile image);

    @Operation(summary = "보상 상품 목록",
        description = "본인 가족 상품을 최신순으로 조회한다. isActive 기본값은 true다. 자녀가 false를 주면 403이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<PageResponse<MarketItemResponse>> list(@Parameter(hidden = true) Long userId, Integer page, Integer size,
                                                        String isActive);

    @Operation(summary = "보상 상품 상세",
        description = "다른 가족은 403, 자녀의 판매 중지 상품은 404다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MarketItemResponse> get(@Parameter(hidden = true) Long userId, Long id);

    @Operation(summary = "보상 상품 수정",
        description = "부모만 수정한다. request에 없는 필드는 유지하고, description·purchaseMessage의 null은 값을 지운다. "
            + "변경 내용이 없으면 400이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MarketItemResponse> update(@Parameter(hidden = true) Long userId, Long id, MultipartFile request,
                                            MultipartFile image);

    @Operation(summary = "보상 상품 판매 중지",
        description = "행을 삭제하지 않고 isActive를 false로 바꾼다. 이미 중지됐으면 404다. 204를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ResponseEntity<Void> deactivate(@Parameter(hidden = true) Long userId, Long id);

    @Operation(summary = "보상 상품 구매",
        description = "자녀가 포인트를 즉시 차감하고 PENDING 주문을 만든다. 같은 상품은 한 번만 살 수 있다. "
            + "Idempotency-Key가 같고 본문이 같으면 첫 결과를 다시 준다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ResponseEntity<ApiResponse<MarketPurchaseResponse>> purchase(@Parameter(hidden = true) Long userId, Long id,
                                                                  String idempotencyKey, MarketPurchaseRequest request);

    @Operation(summary = "구매 내역",
        description = "부모는 가족 자녀의 보상 구매, 자녀는 본인 구매만 본다. status는 PENDING 또는 FULFILLED다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<PageResponse<MarketOrderResponse>> listOrders(@Parameter(hidden = true) Long userId, Integer page,
                                                               Integer size, String status);

    @Operation(summary = "실물 지급 완료",
        description = "PENDING을 FULFILLED로 바꾼다. 이미 지급된 주문은 최초 시각과 처리자를 유지한 채 200을 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<MarketFulfillResponse> fulfill(@Parameter(hidden = true) Long userId, Long id);
}
