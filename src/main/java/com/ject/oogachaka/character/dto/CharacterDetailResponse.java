package com.ject.oogachaka.character.dto;

import java.time.OffsetDateTime;
import java.util.List;

public record CharacterDetailResponse(
    Long characterId,
    String name,
    String growthStage,
    int exp,
    OffsetDateTime hatchedAt,
    OffsetDateTime createdAt,
    GrowthResponse growth,
    List<EquipmentResponse> equipment
) {
}
