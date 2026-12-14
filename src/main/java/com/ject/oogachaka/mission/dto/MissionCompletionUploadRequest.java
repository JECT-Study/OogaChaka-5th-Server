package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/** multipart 완료 인증의 메타데이터. 사진은 필수 file 파트로 받는다. */
public record MissionCompletionUploadRequest(
    @Schema(description = "보호자에게 전하는 말", nullable = true) @Size(max = 255) String message) {
}
