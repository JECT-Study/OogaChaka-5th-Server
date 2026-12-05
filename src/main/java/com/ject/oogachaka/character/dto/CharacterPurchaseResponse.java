package com.ject.oogachaka.character.dto;

import java.time.OffsetDateTime;

public record CharacterPurchaseResponse(
    Long inventoryId,
    Long itemId,
    long spentPoints,
    long remainingPoints,
    OffsetDateTime purchasedAt
) {
}
