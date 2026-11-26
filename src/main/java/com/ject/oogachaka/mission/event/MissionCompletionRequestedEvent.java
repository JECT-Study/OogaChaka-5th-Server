package com.ject.oogachaka.mission.event;

/** 자녀가 미션 완료 인증을 요청했을 때 발행한다. */
public record MissionCompletionRequestedEvent(Long missionId, Long childUserId, String missionTitle) {
}
