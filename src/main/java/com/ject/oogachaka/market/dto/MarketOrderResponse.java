package com.ject.oogachaka.market.dto;

import com.ject.oogachaka.market.entity.OrderHist;
import java.time.OffsetDateTime;

public record MarketOrderResponse(
    Long orderId,
    Long itemId,
    Long buyerId,
    String productName,
    String productImageUrl,
    long spentPoints,
    String status,
    String purchaseMessage,
    OffsetDateTime purchasedAt,
    OffsetDateTime fulfilledAt
) {

    public static MarketOrderResponse from(OrderHist order) {
        return new MarketOrderResponse(order.getId(), order.getMarketProductId(), order.getUserId(), order.getProductName(),
            order.getProductImageUrl(), order.getSpentPoints(), order.getStatus().name(), order.getPurchaseMessage(),
            MarketItemResponse.utc(order.getCreatedAt()), MarketItemResponse.utc(order.getFulfilledAt()));
    }
}
