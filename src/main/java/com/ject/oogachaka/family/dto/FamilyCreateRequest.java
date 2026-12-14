package com.ject.oogachaka.family.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record FamilyCreateRequest(
    @Schema(description = "자녀 닉네임", example = "차카")
    @NotBlank @Size(max = 30) String childNickname,
    @Schema(description = "기존 자녀 프로필 이미지 URL. 보호 이미지 URL 직접 지정 불가. multipart에서는 생략", example = "https://example.com/child.png", nullable = true)
    @Pattern(regexp = ".*\\S.*") @Size(max = 2048) String childProfileImageUrl
) {
}
