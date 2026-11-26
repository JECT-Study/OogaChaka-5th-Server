package com.ject.oogachaka.mission.event;

/** 부모가 미션 등록 요청을 반려했을 때 발행한다. */
public record MissionRegistrationRejectedEvent(Long missionId, Long childUserId) {
}
