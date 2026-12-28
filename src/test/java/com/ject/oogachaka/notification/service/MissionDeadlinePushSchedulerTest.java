package com.ject.oogachaka.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.service.MissionService;
import com.ject.oogachaka.mission.dto.MissionNotificationTarget;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 미션 조회와 푸시 전송을 목으로 대체해 마감 알림의 미션별 수신자·메시지를 검증한다. */
@ExtendWith(MockitoExtension.class)
class MissionDeadlinePushSchedulerTest {

    @Mock
    private MissionService missionService;

    @Mock
    private PushService pushService;

    @InjectMocks
    private MissionDeadlinePushScheduler scheduler;

    // 오늘 마감인 각 미션의 담당 자녀에게 해당 미션 ID와 마감 문구 두 가지 중 하나를 보낸다.
    @Test
    void 마감_미션마다_담당_자녀에게_알림을_보낸다() {
        Mission first = mission(10L, 3L);
        Mission second = mission(11L, 4L);
        when(missionService.listMissionsDueToday()).thenReturn(List.of(first, second));
        when(missionService.findNotificationTarget(any(), eq(true))).thenAnswer(invocation ->
            Optional.of(MissionNotificationTarget.from(invocation.getArgument(0).equals(10L) ? first : second)));

        scheduler.sendDeadlineReminders();

        assertReminder(3L, "10");
        assertReminder(4L, "11");
    }

    private Mission mission(Long missionId, Long childUserId) {
        Mission mission = mock(Mission.class);
        when(mission.getId()).thenReturn(missionId);
        when(mission.getAssignedChildId()).thenReturn(childUserId);
        return mission;
    }

    private void assertReminder(Long childUserId, String missionId) {
        ArgumentCaptor<PushNotification> notification = ArgumentCaptor.forClass(PushNotification.class);
        verify(pushService).sendToUsers(eq(List.of(childUserId)), notification.capture());
        PushNotification reminder = notification.getValue();
        assertThat(reminder.title()).isEqualTo("피엠핑");
        assertThat(reminder.body()).isIn("미션 시간이 얼마 안 남았는데 잊은건 아니지..? ㅠㅠㅠㅠ", "미션 시간 얼마 안 남았어요. 당장 달려가볼깡?");
        assertThat(reminder.data()).isEqualTo(Map.of("type", "MISSION_DEADLINE_APPROACHING", "missionId", missionId));
    }
}
