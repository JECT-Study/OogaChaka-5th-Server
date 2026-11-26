package com.ject.oogachaka.mission.event;

/** 부모가 미션 등록 요청을 승인했을 때 발행한다. */
public record MissionRegistrationApprovedEvent(Long missionId, Long childUserId, String missionTitle) {
}
