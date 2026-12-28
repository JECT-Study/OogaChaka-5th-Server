package com.ject.oogachaka.notification.service;

import com.ject.oogachaka.notification.entity.DeviceToken;
import com.ject.oogachaka.notification.repository.DeviceTokenRepository;
import com.ject.oogachaka.user.service.UserService;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 사용자들의 등록 기기로 푸시를 보낸다. 받는 사람이 부모든 자녀든 이 메서드를 쓴다.
 * 외부 전송을 DB 트랜잭션으로 감싸지 않도록 클래스 트랜잭션을 두지 않는다.
 * 미션 알림의 호출자는 짧은 상태 조회 트랜잭션을 끝낸 뒤 전송한다.
 */
@Service
@RequiredArgsConstructor
public class PushService {

    private final DeviceTokenRepository deviceTokenRepository;
    private final PushSender pushSender;
    private final UserService userService;

    public void sendToUsers(Collection<Long> userIds, PushNotification notification) {
        List<DeviceToken> devices = deviceTokenRepository.findAllByUserIdIn(userIds);
        if (devices.isEmpty()) {
            return;
        }

        // 이벤트 액터가 아닌 기기 소유자의 최신 계정 설정을 외부 전송 직전에 확인한다.
        Set<Long> enabledUserIds = userService.listPushEnabledUserIds(
            devices.stream().map(DeviceToken::getUserId).distinct().toList());
        devices = devices.stream().filter(device -> enabledUserIds.contains(device.getUserId())).toList();
        if (devices.isEmpty()) {
            return;
        }

        // 앱 삭제 등으로 등록이 해제된 토큰은 다음 발송에서 빠지도록 지운다.
        List<DeviceToken> unregisteredDevices = pushSender.send(devices, notification);
        if (!unregisteredDevices.isEmpty()) {
            deviceTokenRepository.deleteAllInBatch(unregisteredDevices);
        }
    }
}
