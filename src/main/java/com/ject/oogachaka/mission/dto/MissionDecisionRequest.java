package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record MissionDecisionRequest(
    @Schema(description = "승인 여부", example = "false") @NotNull Boolean approved,
    @Schema(description = "반려 시 필수인 사유", example = "사진을 다시 찍어 주세요.") @Size(max = 255) String message) {
}
