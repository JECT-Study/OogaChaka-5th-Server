package com.ject.oogachaka.market.controller;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.PageResponse;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.global.response.code.SuccessCode;
import com.ject.oogachaka.market.dto.MarketFulfillResponse;
import com.ject.oogachaka.market.dto.MarketItemResponse;
import com.ject.oogachaka.market.dto.MarketOrderResponse;
import com.ject.oogachaka.market.dto.MarketPurchaseRequest;
import com.ject.oogachaka.market.dto.MarketPurchaseResponse;
import com.ject.oogachaka.market.service.MarketService;
import java.io.IOException;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
public class MarketController implements MarketControllerDocs {

    private final MarketService marketService;

    @PostMapping(value = "/api/v1/market/items", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<MarketItemResponse>> create(@AuthenticationPrincipal Long userId,
                                                                   @RequestPart(value = "request", required = false) MultipartFile request,
                                                                   @RequestPart(value = "image", required = false) MultipartFile image) {
        MarketItemResponse created = marketService.create(userId, json(request), bytes(image, true),
            image == null ? null : image.getContentType());
        return ResponseEntity.created(URI.create("/api/v1/market/items/" + created.itemId()))
            .body(ApiResponse.success(SuccessCode.CREATED, created));
    }

    @GetMapping("/api/v1/market/items")
    public ApiResponse<PageResponse<MarketItemResponse>> list(@AuthenticationPrincipal Long userId,
                                                               @RequestParam(required = false) Integer page,
                                                               @RequestParam(required = false) Integer size,
                                                               @RequestParam(required = false) String isActive) {
        return ApiResponse.success(marketService.list(userId, page, size, isActive));
    }

    @GetMapping("/api/v1/market/items/{id}")
    public ApiResponse<MarketItemResponse> get(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.success(marketService.get(userId, id));
    }

    @PatchMapping(value = "/api/v1/market/items/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<MarketItemResponse> update(@AuthenticationPrincipal Long userId, @PathVariable Long id,
                                                   @RequestPart(value = "request", required = false) MultipartFile request,
                                                   @RequestPart(value = "image", required = false) MultipartFile image) {
        return ApiResponse.success(marketService.update(userId, id, json(request, false), bytes(image, false),
            image == null ? null : image.getContentType()));
    }

    @DeleteMapping("/api/v1/market/items/{id}")
    public ResponseEntity<Void> deactivate(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        marketService.deactivate(userId, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/market/items/{id}/purchases")
    public ResponseEntity<ApiResponse<MarketPurchaseResponse>> purchase(@AuthenticationPrincipal Long userId,
                                                                         @PathVariable Long id,
                                                                         @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                                         @RequestBody(required = false) MarketPurchaseRequest request) {
        Long expectedPrice = request == null ? null : request.expectedPrice();
        MarketPurchaseResponse purchased = marketService.purchase(userId, id, expectedPrice, idempotencyKey);
        return ResponseEntity.status(SuccessCode.CREATED.getHttpStatus())
            .body(ApiResponse.success(SuccessCode.CREATED, purchased));
    }

    @GetMapping("/api/v1/market/orders")
    public ApiResponse<PageResponse<MarketOrderResponse>> listOrders(@AuthenticationPrincipal Long userId,
                                                                      @RequestParam(required = false) Integer page,
                                                                      @RequestParam(required = false) Integer size,
                                                                      @RequestParam(required = false) String status) {
        return ApiResponse.success(marketService.listOrders(userId, page, size, status));
    }

    @PostMapping("/api/v1/market/orders/{id}/fulfill")
    public ApiResponse<MarketFulfillResponse> fulfill(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return ApiResponse.success(marketService.fulfill(userId, id));
    }

    private static byte[] json(MultipartFile request) {
        return json(request, true);
    }

    private static byte[] json(MultipartFile request, boolean required) {
        if (request == null || request.isEmpty()) {
            if (required) {
                throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
            }
            return null;
        }
        String contentType = request.getContentType();
        if (contentType != null && !contentType.toLowerCase().startsWith("application/json")) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        }
        return readBytes(request, ErrorCode.INVALID_PRODUCT_REQUEST);
    }

    private static byte[] bytes(MultipartFile file, boolean required) {
        if (file == null || file.isEmpty()) {
            if (required) {
                throw new BusinessException(ErrorCode.INVALID_PRODUCT_REQUEST);
            }
            return null;
        }
        return readBytes(file, ErrorCode.INVALID_IMAGE);
    }

    private static byte[] readBytes(MultipartFile file, ErrorCode unreadable) {
        try {
            return file.getBytes();
        } catch (IOException exception) {
            throw new BusinessException(unreadable);
        }
    }
}
