package com.ject.oogachaka.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.service.MissionService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 미션 조회와 푸시 전송을 목으로 대체해 스케줄러의 조회 날짜와 미션별 수신자·메시지를 검증한다. */
@ExtendWith(MockitoExtension.class)
class MissionDeadlinePushSchedulerTest {

    @Mock
    private MissionService missionService;

    @Mock
    private PushService pushService;

    @InjectMocks
    private MissionDeadlinePushScheduler scheduler;

    // 한국 날짜로 조회한 각 미션의 담당 자녀에게 해당 미션 ID와 마감 문구 두 가지 중 하나를 보낸다.
    @Test
    void 마감_미션마다_담당_자녀에게_알림을_보낸다() {
        Mission first = mission(10L, 3L);
        Mission second = mission(11L, 4L);
        when(missionService.listMissionsDueForReminder(any(LocalDate.class))).thenReturn(List.of(first, second));
        ZoneId seoul = ZoneId.of("Asia/Seoul");
        LocalDate before = LocalDate.now(seoul);

        scheduler.sendDeadlineReminders();

        ArgumentCaptor<LocalDate> date = ArgumentCaptor.forClass(LocalDate.class);
        verify(missionService).listMissionsDueForReminder(date.capture());
        assertThat(date.getValue()).isBetween(before, LocalDate.now(seoul));
        assertReminder(3L, "10");
        assertReminder(4L, "11");
        verifyNoMoreInteractions(pushService);
    }

    // 첫 미션의 전송에서 예외가 발생해도 다음 미션의 담당 자녀에게 마감 알림을 보낸다.
    @Test
    void 첫_미션_전송이_실패해도_다음_미션의_담당_자녀에게_알림을_보낸다() {
        Mission first = mission(10L, 3L);
        Mission second = mission(11L, 4L);
        when(missionService.listMissionsDueForReminder(any(LocalDate.class))).thenReturn(List.of(first, second));
        doThrow(new IllegalStateException()).when(pushService).sendToUsers(eq(List.of(3L)), any());

        scheduler.sendDeadlineReminders();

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
