package com.ject.oogachaka.mission.event;

/** 자녀가 미션 등록을 요청하거나 반려된 등록 요청을 고쳐 재요청했을 때 발행한다. */
public record MissionRegistrationRequestedEvent(Long missionId, Long childUserId, String missionTitle) {
}
