package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record MissionSummaryResponse(
    @Schema(description = "조회 조건에 맞는 미션 수. 기본값은 등록 대기·등록 반려 제외", example = "5") long total,
    @Schema(description = "완료한 미션 수", example = "2") long completed,
    @Schema(description = "아직 완료하지 않은 미션 수", example = "3") long incomplete) {
}
