package com.ject.oogachaka.notification.service;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.event.MissionEvent;
import com.ject.oogachaka.mission.service.MissionService;
import com.ject.oogachaka.mission.dto.MissionNotificationTarget;
import java.util.Optional;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 사용자·가족 조회와 푸시 전송을 목으로 대체해 행동별 수신자, 문구와 화면 이동용 data를 검증한다. */
@ExtendWith(MockitoExtension.class)
class MissionPushListenerTest {

    private static final Long FAMILY = 5L;
    private static final Long CHILD = 3L;

    @Mock
    private UserService userService;

    @Mock
    private FamilyService familyService;

    @Mock
    private PushService pushService;

    @Mock private MissionService missionService;

    @BeforeEach
    void allowActiveNotification() {
        when(missionService.findNotificationTarget(any(), eq(false))).thenAnswer(invocation -> {
            Long id = invocation.getArgument(0);
            return Optional.of(new MissionNotificationTarget(id, FAMILY, CHILD, id.equals(10L) ? "책 읽기" : "방 정리"));
        });
    }

    @InjectMocks
    private MissionPushListener listener;

    // 자녀가 완료 인증을 보내면 같은 가족의 부모 전원에게 자녀 닉네임과 미션 제목을 알린다.
    @Test
    void 완료_인증_요청을_가족_부모_전원에게_보낸다() {
        stubParents();

        listener.onMissionEvent(new MissionEvent(MissionActionType.COMPLETION_REQUESTED, 10L, FAMILY, CHILD, "책 읽기"));

        verify(pushService).sendToUsers(List.of(1L, 2L), new PushNotification("우가차차",
            "하늘님이 '책 읽기' 완료 인증을 보냈어요. 확인해주세요.",
            Map.of("type", "MISSION_COMPLETION_REQUESTED", "missionId", "10")));
    }

    // 반려된 등록 요청을 고쳐 다시 보내도 첫 등록 요청과 같은 문구로 부모 전원에게 알린다.
    @Test
    void 등록_재요청도_등록_요청_알림으로_부모_전원에게_보낸다() {
        stubParents();

        listener.onMissionEvent(new MissionEvent(MissionActionType.REGISTRATION_RESUBMITTED, 11L, FAMILY, CHILD, "방 정리"));

        verify(pushService).sendToUsers(List.of(1L, 2L), new PushNotification("우가차차",
            "하늘님이 '방 정리' 미션을 요청했어요. 내용을 확인해주세요.",
            Map.of("type", "MISSION_REGISTRATION_REQUESTED", "missionId", "11")));
    }

    // 등록이 승인되면 담당 자녀 한 명에게 미션 제목이 담긴 승인 알림과 해당 미션 ID를 보낸다.
    @Test
    void 등록_승인을_담당_자녀에게_보낸다() {
        listener.onMissionEvent(new MissionEvent(MissionActionType.REGISTRATION_APPROVED, 12L, FAMILY, CHILD, "방 정리"));

        verify(pushService).sendToUsers(List.of(CHILD), new PushNotification("피엠핑",
            "수락 성공!! 내가 제안한 '방 정리' 미션 부모님이 승인하셨어용! 바로 고고!",
            Map.of("type", "MISSION_REGISTRATION_APPROVED", "missionId", "12")));
    }

    private void stubParents() {
        when(userService.getUser(CHILD)).thenReturn(User.create("하늘"));
        when(familyService.listUserIds(FAMILY, FamilyRole.PARENT)).thenReturn(List.of(1L, 2L));
    }
}
