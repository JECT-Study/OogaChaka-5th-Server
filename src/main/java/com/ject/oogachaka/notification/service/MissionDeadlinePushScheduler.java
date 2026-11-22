package com.ject.oogachaka.notification.service;

import com.ject.oogachaka.mission.entity.Mission;
import com.ject.oogachaka.mission.service.MissionService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class MissionDeadlinePushScheduler {

    private final MissionService missionService;
    private final PushService pushService;

    // 마감은 한국 시간으로 종료일 24시여서 5시간 전인 19시에 보낸다.
    @Scheduled(cron = "0 0 19 * * *", zone = "Asia/Seoul")
    public void sendDeadlineReminders() {
        // 서버 JVM 시간대가 UTC라서 한국 날짜를 직접 구한다.
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        for (Mission mission : missionService.listMissionsDueForReminder(today)) {
            try {
                pushService.sendToUsers(List.of(mission.getAssignedChildId()),
                    PushNotification.missionDeadlineApproaching(mission.getId()));
            } catch (RuntimeException exception) {
                // 한 미션의 전송 실패로 다른 미션의 당일 알림까지 누락되는 것을 막는다.
                log.warn("미션 마감 알림 전송 실패. missionId={}, exceptionType={}", mission.getId(),
                    exception.getClass().getSimpleName());
            }
        }
    }
}
