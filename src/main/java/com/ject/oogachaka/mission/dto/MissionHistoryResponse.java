package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public record MissionHistoryResponse(
    @Schema(description = "미션 이력 ID", example = "21") Long historyId,
    @Schema(description = "행동 유형", example = "COMPLETION_REQUESTED") MissionActionType actionType,
    @Schema(description = "행동한 사용자", example = "{\"userId\":42,\"nickname\":\"차카\",\"familyRole\":\"CHILD\"}") MissionUserResponse actor,
    @Schema(description = "인증 메시지 또는 반려 사유", example = "책을 다 읽었어요.") String message,
    @Schema(description = "인증 사진 URL. 업로드된 이미지는 Bearer 인증이 필요한 /api/v1/images/{id}, 기존 URL은 저장된 값", example = "/api/v1/images/27d127da-e7a9-4f33-a285-e1975894fa03") String imageUrl,
    @Schema(description = "행동 시각 (오프셋 포함)", example = "2026-11-22T07:00:00Z") OffsetDateTime createdAt) {

    public static MissionHistoryResponse of(MissionHistory history, User actor, Mission mission) {
        // 앱이 현지 시각으로 변환할 수 있도록 저장 기준인 서버 JVM 시간대의 오프셋을 붙인다.
        OffsetDateTime createdAt = history.getCreatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime();
        return new MissionHistoryResponse(history.getId(), history.getActionType(),
            MissionUserResponse.of(actor, mission), history.getMessage(),
            history.getImageUrl(), createdAt);
    }
}
