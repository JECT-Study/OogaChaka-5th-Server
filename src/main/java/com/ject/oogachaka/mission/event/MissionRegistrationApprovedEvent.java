package com.ject.oogachaka.mission.event;

/**
 * 부모가 미션 등록 요청을 승인했을 때 발행한다.
 * 미션 상태를 바꾸는 트랜잭션 안에서 발행해야 커밋 후 담당 자녀에게 푸시가 나간다.
 */
public record MissionRegistrationApprovedEvent(Long missionId, Long childUserId, String missionTitle) {
}
