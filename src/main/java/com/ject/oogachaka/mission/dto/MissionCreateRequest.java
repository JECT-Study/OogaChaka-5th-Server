package com.ject.oogachaka.mission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import tools.jackson.databind.annotation.JsonDeserialize;

public record MissionCreateRequest(
    @Schema(description = "미션 제목", example = "책 한 권 읽기") @NotBlank @Size(max = 64) String title,
    // utf8mb4에서 UTF-16 코드 단위당 최대 3바이트이므로 20,000단위는 TEXT 용량 안에 들어간다.
    @Schema(description = "미션 내용", example = "읽고 싶은 책을 골라 끝까지 읽어요.") @Size(max = 20000) String content,
    @Schema(description = "종료일. 시작일은 받지 않고 서버가 정한다", example = "2026-11-28") @NotNull LocalDate endDate,
    @Schema(description = "구버전 선택 금액. 신규는 난이도 또는 이 값 중 하나 필수. 난이도 생략 시 100·300·500만 허용. 100.0처럼 정확히 정수인 표기는 허용, 소수부가 있거나 난이도와 충돌하면 400", example = "100")
    @JsonDeserialize(using = MissionRewardPointDeserializer.class) @PositiveOrZero Long rewardPoint,
    @Schema(description = "담당 자녀의 사용자 ID. 부모 생성 시 같은 가족의 자녀 ID가 필수다(연결 전에도 가능). "
        + "자녀의 등록 요청·재요청에서는 이 값을 무시하고 자녀 자신이 담당이다", example = "42")
    Long assignedChildId,
    @Schema(description = "선택. 신규 생략/null은 OTHER(기타), 재제안 생략/null은 유지. 정의되지 않은 값은 400", example = "READING")
    MissionCategory category,
    @Schema(description = "신규는 난이도 또는 rewardPoint 필수. LOW 하 100P, MEDIUM 중 300P, HIGH 상 500P. 자녀 제안 후 부모가 확정. 재제안 생략은 원액 보존", example = "LOW")
    MissionDifficulty difficulty) {

    public MissionCreateRequest(String title, String content, LocalDate endDate, Long rewardPoint, Long assignedChildId) {
        this(title, content, endDate, rewardPoint, assignedChildId, null, null);
    }
}
