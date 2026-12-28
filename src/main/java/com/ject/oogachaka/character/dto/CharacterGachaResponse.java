package com.ject.oogachaka.character.dto;

import com.ject.oogachaka.character.enums.EquipSlot;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

public record CharacterGachaResponse(
    Long inventoryId,
    Long itemId,
    String name,
    @Schema(description = "소품 설명. 없으면 null", nullable = true) String description,
    @Schema(description = "소품 이미지 URL. 없으면 null", nullable = true) String imageUrl,
    EquipSlot equipSlot,
    long spentPoints,
    long remainingPoints,
    OffsetDateTime drawnAt
) {
}
