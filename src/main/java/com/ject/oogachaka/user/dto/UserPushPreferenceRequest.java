package com.ject.oogachaka.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record UserPushPreferenceRequest(
    @NotNull @Schema(description = "계정의 전체 푸시 수신 여부", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
    Boolean enabled
) {
}
