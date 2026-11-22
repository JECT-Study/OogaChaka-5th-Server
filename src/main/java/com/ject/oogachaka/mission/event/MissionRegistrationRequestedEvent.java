package com.ject.oogachaka.mission.event;

/**
 * 자녀가 미션 등록을 요청하거나 반려된 등록 요청을 고쳐 재요청했을 때 발행한다.
 * 미션 상태를 바꾸는 트랜잭션 안에서 발행해야 커밋 후 부모에게 푸시가 나간다.
 */
public record MissionRegistrationRequestedEvent(Long missionId, Long childUserId, String missionTitle) {
}
