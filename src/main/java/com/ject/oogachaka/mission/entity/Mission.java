package com.ject.oogachaka.mission.entity;

import com.ject.oogachaka.global.entity.BaseTimeEntity;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.enums.MissionStatus;
import com.ject.oogachaka.mission.enums.MissionCategory;
import com.ject.oogachaka.mission.enums.MissionDifficulty;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

/**
 * 미션. 기간은 날짜 단위이므로 start_at과 end_at에는 각각 시작일과 종료일의 0시를 저장한다.
 * 시작일은 부모가 만든 날이다. 자녀가 요청한 미션은 승인 전까지 요청한 날을 두었다가 승인한 날로 확정한다.
 */
@Getter
@Entity
@SQLRestriction("deleted_at is null")
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Mission extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long familyId;

    @Column(nullable = false)
    private Long createdUserId;

    @Column(nullable = false)
    private Long assignedChildId;

    private Long assignedParentId;

    @Column(nullable = false)
    private long conditionVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private MissionCategory category;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 32)
    private MissionDifficulty difficulty;

    private LocalDateTime firstCompletionRequestedAt;

    private LocalDateTime deletedAt;

    @Column(nullable = false, length = 64)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String content;

    private LocalDateTime startAt;

    private LocalDateTime endAt;

    @Column(nullable = false)
    private long rewardPoint;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private MissionStatus status;

    private LocalDateTime completedAt;

    public static Mission create(Long familyId, Long parentUserId, Long childUserId, String title, String content,
                                 LocalDate startDate, LocalDate endDate, long rewardPoint) {
        Mission mission = Mission.builder()
                .familyId(familyId)
                .createdUserId(parentUserId)
                .assignedChildId(childUserId)
                .assignedParentId(parentUserId)
                .category(MissionCategory.OTHER)
                .status(MissionStatus.TODO)
                .build();
        mission.updateDetails(title, content, startDate, endDate, rewardPoint);
        return mission;
    }

    public static Mission propose(Long familyId, Long childUserId, String title, String content,
                                  LocalDate startDate, LocalDate endDate, long rewardPoint) {
        Mission mission = Mission.builder()
                .familyId(familyId)
                .createdUserId(childUserId)
                .assignedChildId(childUserId)
                .category(MissionCategory.OTHER)
                .status(MissionStatus.PROPOSED)
                .build();
        mission.updateDetails(title, content, startDate, endDate, rewardPoint);
        return mission;
    }

    public LocalDate getStartDate() {
        return startAt.toLocalDate();
    }

    public LocalDate getEndDate() {
        return endAt.toLocalDate();
    }

    public void approveRegistration(LocalDate startDate, Long parentId, MissionDifficulty confirmedDifficulty) {
        validateStatus(MissionStatus.PROPOSED);
        validatePeriod(startDate, getEndDate());
        boolean changed = confirmedDifficulty != null && confirmedDifficulty != difficulty;
        validateVersionCapacity(changed);
        changePolicy(null, confirmedDifficulty, null);
        if (changed) {
            conditionVersion++;
        }
        assignedParentId = parentId;
        startAt = startDate.atStartOfDay();
        status = MissionStatus.TODO;
    }

    // 신규 API만 사용한다. 기존 행의 약속 금액은 이 초기화 경로를 거치지 않는다.
    public void initializePolicy(MissionCategory category, MissionDifficulty difficulty) {
        this.category = category == null ? MissionCategory.OTHER : category;
        this.difficulty = difficulty;
        this.rewardPoint = difficulty.getRewardPoint();
    }

    public void updateBeforeFirstCompletion(String title, String content, LocalDate endDate,
        MissionCategory category, MissionDifficulty difficulty, Long rewardPoint) {
        validateEditable();
        validatePeriod(getStartDate(), endDate == null ? getEndDate() : endDate);
        boolean changed = (title != null && !Objects.equals(title, this.title))
            || (content != null && !Objects.equals(content, this.content))
            || (endDate != null && !endDate.equals(getEndDate()))
            || (category != null && category != this.category)
            || (difficulty != null && difficulty != this.difficulty);
        validateVersionCapacity(changed);
        changePolicy(category, difficulty, rewardPoint);
        if (changed) {
            conditionVersion++;
        }
        if (title != null) {
            this.title = title;
        }
        if (content != null) {
            this.content = content;
        }
        if (endDate != null) {
            this.endAt = endDate.atStartOfDay();
        }
    }

    public void deleteBeforeFirstCompletion(LocalDateTime deletedAt) {
        validateEditable();
        this.deletedAt = deletedAt;
    }

    private void validateEditable() {
        validateStatus(MissionStatus.TODO);
        if (firstCompletionRequestedAt != null || deletedAt != null) {
            throw new BusinessException(ErrorCode.MISSION_INVALID_STATUS);
        }
    }

    // 난이도를 실제로 바꿀 때만 재계산한다. 기존 0점·비표준 금액·동일 난이도는 원액을 보존한다.
    private void changePolicy(MissionCategory category, MissionDifficulty difficulty, Long rewardPoint) {
        long resolvedReward = difficulty != null && difficulty != this.difficulty
            ? difficulty.getRewardPoint() : this.rewardPoint;
        if (rewardPoint != null && rewardPoint != resolvedReward) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        if (category != null) {
            this.category = category;
        }
        if (difficulty != null) {
            this.difficulty = difficulty;
        }
        this.rewardPoint = resolvedReward;
    }

    public void rejectRegistration() {
        validateStatus(MissionStatus.PROPOSED);
        status = MissionStatus.PROPOSAL_REJECTED;
    }

    public void resubmitRegistration(String title, String content, LocalDate startDate, LocalDate endDate,
        MissionCategory category, MissionDifficulty difficulty, Long rewardPoint) {
        validateStatus(MissionStatus.PROPOSAL_REJECTED);
        validatePeriod(startDate, endDate);
        boolean changed = !Objects.equals(title, this.title) || !Objects.equals(content, this.content)
            || !endDate.equals(getEndDate()) || (category != null && category != this.category)
            || (difficulty != null && difficulty != this.difficulty);
        validateVersionCapacity(changed);
        changePolicy(category, difficulty, rewardPoint);
        if (changed) {
            conditionVersion++;
        }
        updateDetails(title, content, startDate, endDate, this.rewardPoint);
        status = MissionStatus.PROPOSED;
    }

    private void validateVersionCapacity(boolean changed) {
        if (changed && conditionVersion == Long.MAX_VALUE) {
            throw new BusinessException(ErrorCode.MISSION_INVALID_STATUS);
        }
    }

    // 클라이언트가 확인한 조건만 비교한다. 사진 촬영 시점이나 사진 내용 자체를 증명하지 않는다.
    public void validateConditionVersion(Long expectedConditionVersion) {
        if (expectedConditionVersion == null ? conditionVersion != 0 : expectedConditionVersion != conditionVersion) {
            throw new BusinessException(ErrorCode.MISSION_CONDITIONS_CHANGED);
        }
    }

    public void requestCompletion() {
        validateStatus(MissionStatus.TODO, MissionStatus.REJECTED);
        if (deletedAt != null) {
            throw new BusinessException(ErrorCode.MISSION_NOT_FOUND);
        }
        if (firstCompletionRequestedAt == null) {
            firstCompletionRequestedAt = LocalDateTime.now();
        }
        status = MissionStatus.VERIFICATION_REQUESTED;
    }

    public void approveCompletion() {
        validateStatus(MissionStatus.VERIFICATION_REQUESTED);
        status = MissionStatus.COMPLETED;
        completedAt = LocalDateTime.now();
    }

    public void rejectCompletion() {
        validateStatus(MissionStatus.VERIFICATION_REQUESTED);
        status = MissionStatus.REJECTED;
    }

    private void validateStatus(MissionStatus... allowedStatuses) {
        if (!List.of(allowedStatuses).contains(status)) {
            throw new BusinessException(ErrorCode.MISSION_INVALID_STATUS);
        }
    }

    private void updateDetails(String title, String content, LocalDate startDate, LocalDate endDate, long rewardPoint) {
        validatePeriod(startDate, endDate);
        this.title = title;
        this.content = content;
        this.startAt = startDate.atStartOfDay();
        this.endAt = endDate.atStartOfDay();
        this.rewardPoint = rewardPoint;
    }

    private static void validatePeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate.isAfter(endDate)) {
            throw new BusinessException(ErrorCode.INVALID_SCHEDULE_TIME);
        }
    }
}
