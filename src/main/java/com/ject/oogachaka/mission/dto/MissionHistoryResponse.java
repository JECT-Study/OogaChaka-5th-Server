package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

public record MissionHistoryResponse(
    @Schema(description = "미션 이력 ID", example = "21") Long historyId,
    @Schema(description = "행동 유형", example = "COMPLETION_REQUESTED") MissionActionType actionType,
    @Schema(description = "행동한 사용자", example = "{\"userId\":42,\"nickname\":\"차카\",\"familyRole\":\"CHILD\"}") MissionUserResponse actor,
    @Schema(description = "인증 메시지 또는 반려 사유", example = "책을 다 읽었어요.") String message,
    @Schema(description = "인증 사진 URL", example = "https://example.com/book.jpg") String imageUrl,
    @Schema(description = "행동 시각", example = "2026-11-22T16:00:00") LocalDateTime createdAt) {

    public static MissionHistoryResponse of(MissionHistory history, User actor) {
        return new MissionHistoryResponse(history.getId(), history.getActionType(),
            MissionUserResponse.of(actor, history.getActionType().getActorRole()), history.getMessage(),
            history.getImageUrl(), history.getCreatedAt());
    }
}
