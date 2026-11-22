package com.ject.oogachaka.notification.service;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.mission.event.MissionCompletionRequestedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationApprovedEvent;
import com.ject.oogachaka.mission.event.MissionRegistrationRequestedEvent;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** 사용자·가족 조회와 푸시 전송을 목으로 대체해 이벤트별 수신자, 문구와 화면 이동용 data를 검증한다. */
@ExtendWith(MockitoExtension.class)
class MissionPushListenerTest {

    @Mock
    private UserService userService;

    @Mock
    private FamilyService familyService;

    @Mock
    private PushService pushService;

    @InjectMocks
    private MissionPushListener listener;

    private final MissionCompletionRequestedEvent event = new MissionCompletionRequestedEvent(10L, 3L, "책 읽기");

    // 자녀가 완료 인증을 보내면 같은 가족의 부모 전원에게 자녀 닉네임과 미션 제목을 알린다.
    @Test
    void 완료_인증_요청을_가족_부모_전원에게_보낸다() {
        when(userService.getUser(3L)).thenReturn(child(20L));
        when(familyService.listParentUserIds(20L)).thenReturn(List.of(1L, 2L));

        listener.onMissionCompletionRequested(event);

        verify(pushService).sendToUsers(List.of(1L, 2L), new PushNotification("우가차차",
            "하늘님이 '책 읽기' 완료 인증을 보냈어요. 확인해주세요.",
            Map.of("type", "MISSION_COMPLETION_REQUESTED", "missionId", "10")));
    }

    // 자녀가 미션 등록을 요청하면 같은 가족의 부모 전원에게 등록 요청 문구와 해당 미션 ID를 보낸다.
    @Test
    void 등록_요청을_가족_부모_전원에게_보낸다() {
        when(userService.getUser(3L)).thenReturn(child(20L));
        when(familyService.listParentUserIds(20L)).thenReturn(List.of(1L, 2L));

        listener.onMissionRegistrationRequested(new MissionRegistrationRequestedEvent(11L, 3L, "방 정리"));

        verify(pushService).sendToUsers(List.of(1L, 2L), new PushNotification("우가차차",
            "하늘님이 '방 정리' 미션을 요청했어요. 내용을 확인해주세요.",
            Map.of("type", "MISSION_REGISTRATION_REQUESTED", "missionId", "11")));
    }

    // 등록이 승인되면 이벤트의 담당 자녀 한 명에게 미션 제목이 담긴 승인 알림과 해당 미션 ID를 보낸다.
    @Test
    void 등록_승인을_담당_자녀에게_보낸다() {
        listener.onMissionRegistrationApproved(new MissionRegistrationApprovedEvent(12L, 4L, "방 정리"));

        verify(pushService).sendToUsers(List.of(4L), new PushNotification("피엠핑",
            "수락 성공!! 내가 제안한 '방 정리' 미션 부모님이 승인하셨어용! 바로 고고!",
            Map.of("type", "MISSION_REGISTRATION_APPROVED", "missionId", "12")));
    }

    // 가족이나 부모가 없으면 보내지 않는다.
    @Test
    void 부모가_없으면_보내지_않는다() {
        when(userService.getUser(3L)).thenReturn(child(null));
        when(familyService.listParentUserIds(null)).thenReturn(List.of());

        listener.onMissionCompletionRequested(event);

        verifyNoInteractions(pushService);
    }

    private User child(Long familyMemberId) {
        User child = User.create("하늘");
        ReflectionTestUtils.setField(child, "familyMemberId", familyMemberId);
        return child;
    }
}
