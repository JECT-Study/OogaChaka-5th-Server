package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;

public record MissionResponse(
    @Schema(description = "미션 ID", example = "10") Long missionId,
    @Schema(description = "미션 제목", example = "책 한 권 읽기") String title,
    @Schema(description = "완료 보상 포인트", example = "100") long rewardPoint,
    @Schema(description = "미션 상태", example = "TODO") MissionStatus status,
    @Schema(description = "시작일. 자녀가 요청한 미션은 승인 전에는 요청한 날, 승인 후에는 승인한 날", example = "2026-11-22") LocalDate startDate,
    @Schema(description = "종료일", example = "2026-11-28") LocalDate endDate,
    @Schema(description = "미션 분류. 기존 미분류는 OTHER", example = "READING") MissionCategory category,
    @Schema(description = "제안 또는 확정 난이도. 기존 데이터는 null이며 rewardPoint가 약속 금액", example = "LOW") MissionDifficulty difficulty,
    @Schema(description = "담당 부모 ID. 자녀 제안 승인 전 및 과거 담당자 근거가 없으면 null", example = "41") Long assignedParentId) {

    public static MissionResponse from(Mission mission) {
        return new MissionResponse(mission.getId(), mission.getTitle(), mission.getRewardPoint(), mission.getStatus(),
            mission.getStartDate(), mission.getEndDate(), mission.getCategory(), mission.getDifficulty(), mission.getAssignedParentId());
    }
}
