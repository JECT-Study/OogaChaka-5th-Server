package com.ject.oogachaka.mission.event;

/** 부모가 미션 완료 인증을 반려했을 때 발행한다. */
public record MissionCompletionRejectedEvent(Long missionId, Long childUserId) {
}
