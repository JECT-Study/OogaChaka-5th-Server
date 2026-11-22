package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record MissionCompletionRequest(
    @Schema(description = "인증 사진 URL", example = "https://example.com/book.jpg") @NotBlank @Size(max = 2048) String imageUrl,
    @Schema(description = "보호자에게 전하는 말", example = "책을 다 읽었어요.") @Size(max = 255) String message) {
}
