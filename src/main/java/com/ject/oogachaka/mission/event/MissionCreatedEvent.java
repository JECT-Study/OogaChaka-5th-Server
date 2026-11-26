package com.ject.oogachaka.mission.event;

/** 부모가 미션을 만들었을 때 발행한다. */
public record MissionCreatedEvent(Long missionId, Long childUserId) {
}
