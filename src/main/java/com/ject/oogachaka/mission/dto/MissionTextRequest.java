package com.ject.oogachaka.mission.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "문자 전송. 두 필드는 필수이며 발신자·역할·시각·사진은 입력할 수 없다.",
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public record MissionTextRequest(
    @Schema(description = "클라이언트가 전송 전에 저장한 고유 키. ASCII 영숫자와 . _ : -로 1~64자. 대소문자를 구별한다.",
        requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 64,
        pattern = "^[A-Za-z0-9._:-]{1,64}$", example = "d78e2a70-e858-4bc3-bdb6-16b8105314b8") String clientMessageId,
    @Schema(description = "앞뒤 공백과 줄바꿈을 그대로 보존하는 본문. 공백·제어·형식·변형 선택자·빈 채움 문자만 있는 입력은 거절한다. 최대 1000 유니코드 코드 포인트이며 정상 이모지 조합은 그대로 보존한다.",
        requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 1000,
        example = "책을 다 읽었어요!") String text) {

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("지원하지 않는 문자 입력 필드입니다.");
    }
}
