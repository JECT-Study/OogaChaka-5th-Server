package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.PositiveOrZero;

/** multipart 완료 인증의 메타데이터. 사진은 필수 file 파트로 받는다. */
public record MissionCompletionUploadRequest(
    @Schema(description = "보호자에게 전하는 말", nullable = true) @Size(max = 255) String message,
    @Schema(description = "상세에서 확인한 conditionVersion. 선택 입력이며 현재 버전 0만 생략 허용. 수정 후 또는 과거 미확인 행에서 누락·불일치는 사진 저장 전 409 MISSION_CONDITIONS_CHANGED. 재조회·조건 확인 후 새 값으로 제출", example = "1")
    @PositiveOrZero Long expectedConditionVersion) {
    public MissionCompletionUploadRequest(String message) {
        this(message, null);
    }
}
