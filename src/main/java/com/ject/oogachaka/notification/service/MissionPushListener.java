package com.ject.oogachaka.notification.service;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.mission.event.MissionEvent;
import com.ject.oogachaka.mission.service.MissionService;
import com.ject.oogachaka.user.service.UserService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 미션 상태를 바꾼 트랜잭션이 커밋된 뒤에만 보낸다. 트랜잭션 밖에서 발행한 이벤트는 받지 않는다.
 * 전송은 별도 스레드에서 해 미션 요청의 응답을 늦추지 않는다.
 */
@Component
@RequiredArgsConstructor
public class MissionPushListener {

    private final UserService userService;
    private final FamilyService familyService;
    private final PushService pushService;
    private final MissionService missionService;

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionEvent(MissionEvent event) {
        missionService.findNotificationTarget(event.missionId(), false).ifPresent(target ->
            sendEvent(new MissionEvent(event.action(), target.missionId(), target.familyId(), target.childUserId(), target.missionTitle())));
    }

    private void sendEvent(MissionEvent event) {
        Long missionId = event.missionId();
        String title = event.missionTitle();
        switch (event.action()) {
            case REGISTRATION_REQUESTED, REGISTRATION_RESUBMITTED -> sendToParents(event,
                PushNotification.missionRegistrationRequested(childNickname(event), missionId, title));
            case COMPLETION_REQUESTED, COMPLETION_RETRIED -> sendToParents(event,
                PushNotification.missionCompletionRequested(childNickname(event), missionId, title));
            case CREATED -> sendToChild(event, PushNotification.missionCreated(missionId));
            case REGISTRATION_APPROVED -> sendToChild(event, PushNotification.missionRegistrationApproved(missionId, title));
            case REGISTRATION_REJECTED -> sendToChild(event, PushNotification.missionRegistrationRejected(missionId));
            case COMPLETION_APPROVED -> sendToChild(event, PushNotification.missionCompletionApproved(missionId));
            case COMPLETION_REJECTED -> sendToChild(event, PushNotification.missionCompletionRejected(missionId));
        }
    }

    private String childNickname(MissionEvent event) {
        return userService.getUser(event.childUserId()).getNickname();
    }

    private void sendToParents(MissionEvent event, PushNotification notification) {
        pushService.sendToUsers(familyService.listUserIds(event.familyId(), FamilyRole.PARENT), notification);
    }

    private void sendToChild(MissionEvent event, PushNotification notification) {
        pushService.sendToUsers(List.of(event.childUserId()), notification);
    }
}
