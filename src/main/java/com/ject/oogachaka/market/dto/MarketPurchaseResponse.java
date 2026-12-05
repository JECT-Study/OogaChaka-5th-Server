package com.ject.oogachaka.market.dto;

import com.ject.oogachaka.market.entity.OrderHist;
import java.time.OffsetDateTime;

public record MarketPurchaseResponse(
    Long orderId,
    Long itemId,
    String productName,
    String productImageUrl,
    long spentPoints,
    long remainingPoints,
    String status,
    String purchaseMessage,
    OffsetDateTime purchasedAt,
    OffsetDateTime fulfilledAt
) {

    public static MarketPurchaseResponse of(OrderHist order, long remainingPoints) {
        return new MarketPurchaseResponse(order.getId(), order.getMarketProductId(), order.getProductName(),
            order.getProductImageUrl(), order.getSpentPoints(), remainingPoints, order.getStatus().name(),
            order.getPurchaseMessage(), MarketItemResponse.utc(order.getCreatedAt()),
            MarketItemResponse.utc(order.getFulfilledAt()));
    }
}
