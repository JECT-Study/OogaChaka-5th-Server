package com.ject.oogachaka.character.dto;

public record GrowthResponse(
    long stageStartExp,
    Long nextStageExp,
    int progressPercent,
    boolean isMaxStage
) {
}
