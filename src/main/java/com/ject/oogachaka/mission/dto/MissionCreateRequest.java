package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record MissionCreateRequest(
    @Schema(description = "미션 제목", example = "책 한 권 읽기") @NotBlank @Size(max = 64) String title,
    @Schema(description = "미션 내용", example = "읽고 싶은 책을 골라 끝까지 읽어요.") String content,
    @Schema(description = "시작일", example = "2026-11-22") @NotNull LocalDate startDate,
    @Schema(description = "종료일", example = "2026-11-28") @NotNull LocalDate endDate,
    @Schema(description = "완료 보상 포인트", example = "100") @NotNull @PositiveOrZero Long rewardPoint) {
}
