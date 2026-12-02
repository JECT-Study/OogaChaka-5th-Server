package com.ject.oogachaka.market.controller;

import com.ject.oogachaka.market.service.MarketService;
import com.ject.oogachaka.market.storage.ImageStorage.StoredImage;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** 상품·주문 사진을 인증된 가족에게 바이너리로 돌려준다. */
@RestController
@RequiredArgsConstructor
public class MarketImageController {

    private final MarketService marketService;

    @GetMapping("/api/v1/images/market-items/{id}")
    public ResponseEntity<byte[]> item(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return bytes(marketService.loadItemImage(userId, id));
    }

    @GetMapping("/api/v1/images/market-orders/{id}")
    public ResponseEntity<byte[]> order(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        return bytes(marketService.loadOrderImage(userId, id));
    }

    private static ResponseEntity<byte[]> bytes(StoredImage image) {
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(image.contentType()))
            .body(image.content());
    }
}
