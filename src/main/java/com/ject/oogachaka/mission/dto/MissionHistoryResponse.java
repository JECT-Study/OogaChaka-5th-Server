package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public record MissionHistoryResponse(
    @Schema(description = "미션 이력 ID", example = "21") Long historyId,
    @Schema(description = "행동 유형", example = "COMPLETION_REQUESTED") MissionActionType actionType,
    @Schema(description = "행동한 사용자", example = "{\"userId\":42,\"nickname\":\"차카\",\"familyRole\":\"CHILD\"}") MissionUserResponse actor,
    @Schema(description = "인증 메시지 또는 반려 사유", example = "책을 다 읽었어요.") String message,
    @Schema(description = "인증 사진 URL", example = "https://example.com/book.jpg") String imageUrl,
    @Schema(description = "행동 시각 (오프셋 포함)", example = "2026-11-22T07:00:00Z") OffsetDateTime createdAt) {

    public static MissionHistoryResponse of(MissionHistory history, User actor) {
        LocalDateTime createdAt = history.getCreatedAt();
        // 앱이 현지 시각으로 변환할 수 있도록 저장 기준인 서버 JVM 시간대의 오프셋을 붙인다.
        OffsetDateTime createdAtWithOffset = createdAt == null ? null : createdAt.atZone(ZoneId.systemDefault()).toOffsetDateTime();
        return new MissionHistoryResponse(history.getId(), history.getActionType(),
            MissionUserResponse.of(actor, history.getActionType().getActorRole()), history.getMessage(),
            history.getImageUrl(), createdAtWithOffset);
    }
}
