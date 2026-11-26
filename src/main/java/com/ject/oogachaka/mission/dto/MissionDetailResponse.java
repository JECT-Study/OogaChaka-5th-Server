package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public record MissionDetailResponse(
    @Schema(description = "미션 ID", example = "10") Long missionId,
    @Schema(description = "미션 제목", example = "책 한 권 읽기") String title,
    @Schema(description = "미션 내용", example = "읽고 싶은 책을 골라 끝까지 읽어요.") String content,
    @Schema(description = "시작일. 자녀가 요청한 미션은 승인 전에는 요청한 날, 승인 후에는 승인한 날", example = "2026-11-22") LocalDate startDate,
    @Schema(description = "종료일", example = "2026-11-28") LocalDate endDate,
    @Schema(description = "완료 보상 포인트", example = "100") long rewardPoint,
    @Schema(description = "미션 상태", example = "COMPLETED") MissionStatus status,
    @Schema(description = "생성자", example = "{\"userId\":41,\"nickname\":\"우가\",\"familyRole\":\"PARENT\"}") MissionUserResponse createdBy,
    @Schema(description = "담당 자녀", example = "{\"userId\":42,\"nickname\":\"차카\",\"familyRole\":\"CHILD\"}") MissionUserResponse assignedChild,
    @Schema(description = "완료 승인 시각 (오프셋 포함)", example = "2026-11-22T08:00:00Z") OffsetDateTime completedAt,
    @Schema(description = "최근 인증 사진 URL", example = "https://example.com/book.jpg") String completionImageUrl,
    @Schema(description = "최근 인증 메시지", example = "책을 다 읽었어요.") String completionMessage,
    @Schema(description = "최근 인증 요청 시각 (오프셋 포함)", example = "2026-11-22T07:00:00Z") OffsetDateTime completionRequestedAt,
    @Schema(description = "가장 최근 등록 또는 인증 반려 사유", example = "사진을 다시 찍어 주세요.") String rejectionReason) {

    public static MissionDetailResponse of(Mission mission, User creator, User child, MissionHistory completion,
                                           String rejectionReason) {
        // 자녀가 요청한 미션만 만든 사람이 담당 자녀 본인이다.
        FamilyRole creatorRole = mission.getCreatedUserId().equals(mission.getAssignedChildId())
            ? FamilyRole.CHILD : FamilyRole.PARENT;
        return new MissionDetailResponse(mission.getId(), mission.getTitle(), mission.getContent(),
            mission.getStartDate(), mission.getEndDate(), mission.getRewardPoint(), mission.getStatus(),
            MissionUserResponse.of(creator, creatorRole), MissionUserResponse.of(child, FamilyRole.CHILD),
            toOffsetDateTime(mission.getCompletedAt()), completion == null ? null : completion.getImageUrl(),
            completion == null ? null : completion.getMessage(),
            completion == null ? null : toOffsetDateTime(completion.getCreatedAt()), rejectionReason);
    }

    // 앱이 현지 시각으로 변환할 수 있도록 저장 기준인 서버 JVM 시간대의 오프셋을 붙인다.
    private static OffsetDateTime toOffsetDateTime(LocalDateTime value) {
        return value == null ? null : value.atZone(ZoneId.systemDefault()).toOffsetDateTime();
    }
}
