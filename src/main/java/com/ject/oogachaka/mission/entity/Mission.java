package com.ject.oogachaka.mission.entity;

import com.ject.oogachaka.global.entity.BaseTimeEntity;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.mission.enums.MissionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 미션. 기간은 날짜 단위이므로 start_at과 end_at에는 각각 시작일과 종료일의 0시를 저장한다.
 * 시작일은 부모가 만든 날이다. 자녀가 요청한 미션은 승인 전까지 요청한 날을 두었다가 승인한 날로 확정한다.
 */
@Getter
@Entity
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

    public void approveRegistration(LocalDate startDate) {
        validateStatus(MissionStatus.PROPOSED);
        validatePeriod(startDate, getEndDate());
        startAt = startDate.atStartOfDay();
        status = MissionStatus.TODO;
    }

    public void rejectRegistration() {
        validateStatus(MissionStatus.PROPOSED);
        status = MissionStatus.PROPOSAL_REJECTED;
    }

    public void resubmitRegistration(String title, String content, LocalDate startDate, LocalDate endDate,
                                     long rewardPoint) {
        validateStatus(MissionStatus.PROPOSAL_REJECTED);
        updateDetails(title, content, startDate, endDate, rewardPoint);
        status = MissionStatus.PROPOSED;
    }

    public void requestCompletion() {
        validateStatus(MissionStatus.TODO, MissionStatus.REJECTED);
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
