package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record MissionSummaryResponse(
    @Schema(description = "해당 날짜의 등록된 미션 수", example = "5") long total,
    @Schema(description = "완료한 미션 수", example = "2") long completed,
    @Schema(description = "아직 완료하지 않은 미션 수", example = "3") long incomplete) {
}
