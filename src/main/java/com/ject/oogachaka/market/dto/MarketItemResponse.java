package com.ject.oogachaka.market.dto;

import com.ject.oogachaka.market.entity.MarketProduct;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

public record MarketItemResponse(
    Long itemId,
    String name,
    String description,
    String imageUrl,
    long price,
    String purchaseMessage,
    boolean isActive,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {

    public static MarketItemResponse from(MarketProduct product) {
        return new MarketItemResponse(product.getId(), product.getName(), product.getDescription(), product.getImageUrl(),
            product.getPrice(), product.getPurchaseMessage(), product.isActive(),
            utc(product.getCreatedAt()), utc(product.getUpdatedAt()));
    }

    static OffsetDateTime utc(LocalDateTime time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
