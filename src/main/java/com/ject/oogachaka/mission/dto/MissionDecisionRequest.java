package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record MissionDecisionRequest(
    @Schema(description = "승인 여부", example = "false") @NotNull Boolean approved,
    @Schema(description = "반려 시 필수인 사유", example = "사진을 다시 찍어 주세요.") @Size(max = 255) String message,
    @Schema(description = "등록 승인에서만 선택. 생략/null/동일 값은 제안과 약속 금액 유지, 실제 변경 시 서버 재계산. 등록 반려·완료 결정에서는 보내면 400", example = "MEDIUM")
    MissionDifficulty difficulty) {

    public MissionDecisionRequest(Boolean approved, String message) {
        this(approved, message, null);
    }
}
