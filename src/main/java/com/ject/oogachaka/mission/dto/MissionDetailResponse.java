package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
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
    @Schema(description = "최근 인증 사진 URL. 업로드된 이미지는 Bearer 인증이 필요한 /api/v1/images/{id}, 기존 URL은 저장된 값", example = "/api/v1/images/27d127da-e7a9-4f33-a285-e1975894fa03") String completionImageUrl,
    @Schema(description = "최근 인증 메시지", example = "책을 다 읽었어요.") String completionMessage,
    @Schema(description = "최근 인증 요청 시각 (오프셋 포함)", example = "2026-11-22T07:00:00Z") OffsetDateTime completionRequestedAt,
    @Schema(description = "가장 최근 등록 또는 인증 반려 사유", example = "사진을 다시 찍어 주세요.") String rejectionReason,
    @Schema(description = "분류. 기존 미분류는 OTHER", example = "READING") MissionCategory category,
    @Schema(description = "기존 데이터는 null. 실제 지급액은 rewardPoint", example = "LOW") MissionDifficulty difficulty,
    @Schema(description = "담당 부모 ID. 승인 전 또는 과거 근거 부재는 null", example = "41") Long assignedParentId,
    @Schema(description = "인증할 때 expectedConditionVersion으로 돌려줄 현재 조건 버전. 0만 구버전 누락 허용, 양수는 재조회·확인 후 필수", example = "1") long conditionVersion) {

    public static MissionDetailResponse of(Mission mission, User creator, User child, MissionHistory completion,
                                           String rejectionReason) {
        return new MissionDetailResponse(mission.getId(), mission.getTitle(), mission.getContent(),
            mission.getStartDate(), mission.getEndDate(), mission.getRewardPoint(), mission.getStatus(),
            MissionUserResponse.of(creator, mission), MissionUserResponse.of(child, mission),
            toOffsetDateTime(mission.getCompletedAt()), completion == null ? null : completion.getImageUrl(),
            completion == null ? null : completion.getMessage(),
            completion == null ? null : toOffsetDateTime(completion.getCreatedAt()), rejectionReason,
            mission.getCategory(), mission.getDifficulty(), mission.getAssignedParentId(), mission.getConditionVersion());
    }

    // 앱이 현지 시각으로 변환할 수 있도록 저장 기준인 서버 JVM 시간대의 오프셋을 붙인다.
    private static OffsetDateTime toOffsetDateTime(LocalDateTime value) {
        return value == null ? null : value.atZone(ZoneId.systemDefault()).toOffsetDateTime();
    }
}
