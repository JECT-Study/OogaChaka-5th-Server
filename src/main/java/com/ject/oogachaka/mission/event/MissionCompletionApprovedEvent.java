package com.ject.oogachaka.mission.event;

/** 부모가 미션 완료 인증을 승인했을 때 발행한다. */
public record MissionCompletionApprovedEvent(Long missionId, Long childUserId) {
}
