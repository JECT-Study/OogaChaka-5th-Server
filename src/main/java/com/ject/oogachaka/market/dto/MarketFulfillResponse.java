package com.ject.oogachaka.market.dto;

import com.ject.oogachaka.market.entity.OrderHist;
import java.time.OffsetDateTime;

public record MarketFulfillResponse(
    Long orderId,
    String status,
    OffsetDateTime fulfilledAt,
    Long fulfilledBy
) {

    public static MarketFulfillResponse from(OrderHist order) {
        return new MarketFulfillResponse(order.getId(), order.getStatus().name(),
            MarketItemResponse.utc(order.getFulfilledAt()), order.getFulfilledBy());
    }
}
