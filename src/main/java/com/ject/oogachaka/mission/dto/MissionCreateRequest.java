package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record MissionCreateRequest(
    @Schema(description = "미션 제목", example = "책 한 권 읽기") @NotBlank @Size(max = 64) String title,
    // utf8mb4에서 UTF-16 코드 단위당 최대 3바이트이므로 20,000단위는 TEXT 용량 안에 들어간다.
    @Schema(description = "미션 내용", example = "읽고 싶은 책을 골라 끝까지 읽어요.") @Size(max = 20000) String content,
    @Schema(description = "종료일. 시작일은 받지 않고 서버가 정한다", example = "2026-11-28") @NotNull LocalDate endDate,
    @Schema(description = "완료 보상 포인트", example = "100") @NotNull @PositiveOrZero Long rewardPoint,
    @Schema(description = "담당 자녀의 사용자 ID. 부모 생성 시 같은 가족의 자녀 ID가 필수다(연결 전에도 가능). "
        + "자녀의 등록 요청·재요청에서는 이 값을 무시하고 자녀 자신이 담당이다", example = "42")
    Long assignedChildId) {
}
