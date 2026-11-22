package com.ject.oogachaka.mission.event;

/**
 * 부모가 미션을 만들었을 때 발행한다.
 * 미션 상태를 바꾸는 트랜잭션 안에서 발행해야 커밋 후 담당 자녀에게 푸시가 나간다.
 */
public record MissionCreatedEvent(Long missionId, Long childUserId) {
}
