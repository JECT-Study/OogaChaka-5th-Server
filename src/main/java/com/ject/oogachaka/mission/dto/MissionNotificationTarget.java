package com.ject.oogachaka.mission.dto;

import com.ject.oogachaka.mission.entity.Mission;

/** 전송 판단 트랜잭션이 끝난 뒤 사용할 미션 알림 데이터. 엔티티와 DB 연결을 전송기로 넘기지 않는다. */
public record MissionNotificationTarget(Long missionId, Long familyId, Long childUserId, String missionTitle) {
    public static MissionNotificationTarget from(Mission mission) {
        return new MissionNotificationTarget(mission.getId(), mission.getFamilyId(), mission.getAssignedChildId(), mission.getTitle());
    }
}
