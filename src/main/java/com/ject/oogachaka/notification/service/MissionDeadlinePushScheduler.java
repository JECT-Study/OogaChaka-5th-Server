package com.ject.oogachaka.notification.service;

import com.ject.oogachaka.global.config.TimeConfig;
import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.service.MissionService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class MissionDeadlinePushScheduler {

    private final MissionService missionService;
    private final PushService pushService;

    // 마감은 한국 시간으로 종료일 24시여서 5시간 전인 19시에 보낸다.
    @Scheduled(cron = "0 0 19 * * *", zone = TimeConfig.ZONE)
    public void sendDeadlineReminders() {
        for (Mission mission : missionService.listMissionsDueToday()) {
            missionService.findNotificationTarget(mission.getId(), true).ifPresent(target ->
                pushService.sendToUsers(List.of(target.childUserId()),
                    PushNotification.missionDeadlineApproaching(target.missionId())));
        }
    }
}
