package com.ject.oogachaka.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UserProfileUpdateRequest(
    @Schema(description = "새 닉네임", example = "구름", nullable = true)
    @Pattern(regexp = ".*\\S.*") @Size(max = 30) String nickname,
    @Schema(description = "새 프로필 이미지 URL", example = "https://example.com/profile.png", nullable = true)
    @Pattern(regexp = ".*\\S.*") @Size(max = 2048) String profileImageUrl
) {
}
