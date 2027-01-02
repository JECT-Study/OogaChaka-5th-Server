package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.PositiveOrZero;

public record MissionCompletionRequest(
    @Schema(description = "기존 JSON 호출용 인증 사진 URL. 보호 이미지 URL은 지정할 수 없으며 새 파일은 multipart file 파트로 보낸다", example = "https://example.com/book.jpg") @NotBlank @Size(max = 2048) String imageUrl,
    @Schema(description = "보호자에게 전하는 말", example = "책을 다 읽었어요.") @Size(max = 255) String message,
    @Schema(description = "상세에서 확인한 conditionVersion. 소수부가 있는 숫자는 400이며 정수와 정확히 같은 값만 허용. 선택 입력이며 현재 버전 0만 생략 허용. 수정 후 또는 기존 양수 버전에서 누락·불일치는 사진 저장 전 409 MISSION_CONDITIONS_CHANGED. 재조회·조건 확인 후 새 값으로 제출", example = "1")
    @tools.jackson.databind.annotation.JsonDeserialize(using = MissionConditionVersionDeserializer.class)
    @PositiveOrZero Long expectedConditionVersion) {
    public MissionCompletionRequest(String imageUrl, String message) {
        this(imageUrl, message, null);
    }
}
