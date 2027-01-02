package com.ject.oogachaka.mission.enums;

import java.time.LocalDate;

/** 저장 상태를 바꾸지 않고 배정된 미션을 화면에서 분류하는 조회 조건. */
public enum MissionListView {
    ALL,
    IN_PROGRESS,
    ENDED;

    public boolean includes(MissionStatus status, LocalDate endDate, LocalDate today) {
        return switch (status) {
            case PROPOSED, PROPOSAL_REJECTED -> false;
            case COMPLETED -> this != IN_PROGRESS;
            case VERIFICATION_REQUESTED -> this != ENDED;
            // 종료일 당일까지 진행 중이다. 시작일은 기존 상태·종료일 분류처럼 제한하지 않는다.
            case TODO, REJECTED -> this == ALL || (endDate.isBefore(today) ? this == ENDED : this == IN_PROGRESS);
        };
    }
}
