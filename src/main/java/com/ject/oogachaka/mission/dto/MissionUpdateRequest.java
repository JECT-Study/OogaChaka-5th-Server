package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import tools.jackson.databind.annotation.JsonDeserialize;

public record MissionUpdateRequest(
    @Schema(description = "선택. 생략/null은 유지, 공백 불가, 최대 64자", example = "책 두 권 읽기")
    @Pattern(regexp = "(?sU).*\\S.*") @Size(max = 64) String title,
    @Schema(description = "선택. 생략/null은 유지, 빈 문자열은 내용 비우기", example = "동화책 읽기")
    @Size(max = 20000) String content,
    @Schema(description = "선택. 생략/null 유지. 시작일 이전은 거절하며 마감 후 인증 가능 규칙은 유지", example = "2026-12-31")
    LocalDate endDate,
    @Schema(description = "선택. 생략/null 유지", example = "READING") MissionCategory category,
    @Schema(description = "선택. 생략/null/동일 값은 약속 금액 유지. 실제 변경 시에만 서버가 100/300/500 계산", example = "MEDIUM")
    MissionDifficulty difficulty,
    @Schema(description = "구버전 선택 필드. 변경 결과의 약속 금액과 같을 때만 허용. 금액만 변경 불가. 소수부가 있으면 400, 100.0 같은 정확한 정수 표기는 허용", example = "300")
    @JsonDeserialize(using = MissionRewardPointDeserializer.class) Long rewardPoint) {
}
