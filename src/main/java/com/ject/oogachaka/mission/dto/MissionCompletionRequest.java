package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record MissionCompletionRequest(
    @Schema(description = "인증 사진 URL. 이미지 업로드 기능이 생기면 업로드 API가 돌려주는 이미지 ID로 바뀌는 임시 형식", example = "https://example.com/book.jpg") @NotBlank @Size(max = 2048) String imageUrl,
    @Schema(description = "보호자에게 전하는 말", example = "책을 다 읽었어요.") @Size(max = 255) String message) {
}
