package com.ject.oogachaka.mission.event;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.enums.MissionActionType;

/** 미션 상태가 바뀔 때 발행한다. action으로 어떤 변경인지 구분한다. */
public record MissionEvent(MissionActionType action, Long missionId, Long familyId, Long childUserId, String missionTitle) {

    public static MissionEvent of(MissionActionType action, Mission mission) {
        return new MissionEvent(action, mission.getId(), mission.getFamilyId(), mission.getAssignedChildId(), mission.getTitle());
    }
}
