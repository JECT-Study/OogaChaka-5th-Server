package com.ject.oogachaka.character.service;

import com.ject.oogachaka.character.enums.GrowthStage;
import java.time.LocalDateTime;

/** 보상받기가 경험치를 올린 결과. evolved는 성장 단계가 바뀌었는지다. */
public record ExpIncreaseResult(
    Long characterId,
    GrowthStage previousStage,
    GrowthStage growthStage,
    int exp,
    boolean evolved,
    LocalDateTime hatchedAt
) {
}
