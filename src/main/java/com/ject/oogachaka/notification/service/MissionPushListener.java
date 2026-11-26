package com.ject.oogachaka.notification.service;

import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.mission.event.MissionCompletionApprovedEvent;
import com.ject.oogachaka.mission.event.MissionCompletionRejectedEvent;
import com.ject.oogachaka.mission.event.MissionCompletionRequestedEvent;
import com.ject.oogachaka.mission.event.MissionCreatedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationApprovedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationRejectedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationRequestedEvent;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.util.List;
import java.util.function.Function;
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

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionCompletionRequested(MissionCompletionRequestedEvent event) {
        sendToParents(event.childUserId(), nickname ->
            PushNotification.missionCompletionRequested(nickname, event.missionId(), event.missionTitle()));
    }

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionRegistrationRequested(MissionRegistrationRequestedEvent event) {
        sendToParents(event.childUserId(), nickname ->
            PushNotification.missionRegistrationRequested(nickname, event.missionId(), event.missionTitle()));
    }

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionCreated(MissionCreatedEvent event) {
        pushService.sendToUsers(List.of(event.childUserId()), PushNotification.missionCreated(event.missionId()));
    }

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionRegistrationApproved(MissionRegistrationApprovedEvent event) {
        pushService.sendToUsers(List.of(event.childUserId()),
            PushNotification.missionRegistrationApproved(event.missionId(), event.missionTitle()));
    }

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionRegistrationRejected(MissionRegistrationRejectedEvent event) {
        pushService.sendToUsers(List.of(event.childUserId()), PushNotification.missionRegistrationRejected(event.missionId()));
    }

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionCompletionApproved(MissionCompletionApprovedEvent event) {
        pushService.sendToUsers(List.of(event.childUserId()), PushNotification.missionCompletionApproved(event.missionId()));
    }

    @Async("pushExecutor")
    @TransactionalEventListener
    public void onMissionCompletionRejected(MissionCompletionRejectedEvent event) {
        pushService.sendToUsers(List.of(event.childUserId()), PushNotification.missionCompletionRejected(event.missionId()));
    }

    private void sendToParents(Long childUserId, Function<String, PushNotification> notification) {
        User child = userService.getUser(childUserId);
        List<Long> parentUserIds = familyService.listParentUserIds(child.getFamilyMemberId());

        if (parentUserIds.isEmpty()) {
            return;
        }

        pushService.sendToUsers(parentUserIds, notification.apply(child.getNickname()));
    }
}
