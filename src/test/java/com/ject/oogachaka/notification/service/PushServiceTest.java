package com.ject.oogachaka.notification.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.notification.entity.DeviceToken;
import com.ject.oogachaka.notification.enums.DevicePlatform;
import com.ject.oogachaka.notification.repository.DeviceTokenRepository;
import com.ject.oogachaka.user.service.UserService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 발송 대상 조회와 무효 토큰 정리 흐름만 확인한다. 전송기와 DB는 목 객체다. */
@ExtendWith(MockitoExtension.class)
class PushServiceTest {

    @Mock
    private DeviceTokenRepository repository;

    @Mock
    private PushSender pushSender;

    @Mock
    private UserService userService;

    @InjectMocks
    private PushService service;

    private final PushNotification notification = new PushNotification("제목", "내용", Map.of());

    // 등록 기기가 없으면 외부 전송을 호출하지 않는다.
    @Test
    void 기기가_없으면_보내지_않는다() {
        when(repository.findAllByUserIdIn(List.of(1L))).thenReturn(List.of());

        service.sendToUsers(List.of(1L), notification);

        verifyNoInteractions(pushSender);
    }

    // 전송기가 등록 해제됐다고 돌려준 기기만 삭제한다.
    @Test
    void 등록_해제된_기기만_삭제한다() {
        DeviceToken valid = DeviceToken.create(1L, "token-1", "hash-1", DevicePlatform.IOS);
        DeviceToken unregistered = DeviceToken.create(1L, "token-2", "hash-2", DevicePlatform.ANDROID);
        when(repository.findAllByUserIdIn(List.of(1L))).thenReturn(List.of(valid, unregistered));
        when(userService.listPushEnabledUserIds(List.of(1L))).thenReturn(Set.of(1L));
        when(pushSender.send(List.of(valid, unregistered), notification)).thenReturn(List.of(unregistered));

        service.sendToUsers(List.of(1L), notification);

        verify(repository).deleteAllInBatch(List.of(unregistered));
    }

    // 모두 성공하면 삭제하지 않는다.
    @Test
    void 모두_성공하면_삭제하지_않는다() {
        DeviceToken valid = DeviceToken.create(1L, "token-1", "hash-1", DevicePlatform.IOS);
        when(repository.findAllByUserIdIn(List.of(1L))).thenReturn(List.of(valid));
        when(userService.listPushEnabledUserIds(List.of(1L))).thenReturn(Set.of(1L));
        when(pushSender.send(List.of(valid), notification)).thenReturn(List.of());

        service.sendToUsers(List.of(1L), notification);

        verify(repository, never()).deleteAllInBatch(any());
    }

    // 두 계정의 여러 기기 중 비활성 계정만 제외하고, 설정 변경 후 같은 토큰으로 다시 보낸다.
    @Test
    void 매번_최신_수신_설정을_확인하고_비활성_계정의_기기는_보존한다() {
        DeviceToken first = DeviceToken.create(1L, "one-ios", "hash-1", DevicePlatform.IOS);
        DeviceToken second = DeviceToken.create(1L, "one-android", "hash-2", DevicePlatform.ANDROID);
        DeviceToken other = DeviceToken.create(2L, "two-web", "hash-3", DevicePlatform.WEB);
        List<DeviceToken> devices = List.of(first, second, other);
        when(repository.findAllByUserIdIn(List.of(1L, 2L))).thenReturn(devices);
        when(userService.listPushEnabledUserIds(List.of(1L, 2L)))
            .thenReturn(Set.of(2L), Set.of(), Set.of(1L, 2L));
        when(pushSender.send(List.of(other), notification)).thenReturn(List.of());
        when(pushSender.send(devices, notification)).thenReturn(List.of());

        service.sendToUsers(List.of(1L, 2L), notification);
        service.sendToUsers(List.of(1L, 2L), notification);
        service.sendToUsers(List.of(1L, 2L), notification);

        verify(pushSender).send(List.of(other), notification);
        verify(pushSender).send(devices, notification);
        verify(repository, never()).deleteAllInBatch(any());
    }

    // 비활성 사용자 기기만 있으면 기기 전송기 자체를 호출하지 않고 토큰을 남긴다.
    @Test
    void 모든_수신자가_비활성이면_전송_호출이_없다() {
        DeviceToken device = DeviceToken.create(1L, "one-ios", "hash-1", DevicePlatform.IOS);
        when(repository.findAllByUserIdIn(List.of(1L))).thenReturn(List.of(device));
        when(userService.listPushEnabledUserIds(List.of(1L))).thenReturn(Set.of());

        service.sendToUsers(List.of(1L), notification);

        verifyNoInteractions(pushSender);
        verify(repository, never()).deleteAllInBatch(any());
    }

    // 요청 ID 대신 조회한 기기의 현재 소유자로 설정을 확인한다.
    @Test
    void 조회된_기기_소유자의_설정을_사용한다() {
        DeviceToken moved = DeviceToken.create(2L, "moved-ios", "hash-moved", DevicePlatform.IOS);
        when(repository.findAllByUserIdIn(List.of(1L, 2L, 3L))).thenReturn(List.of(moved));
        when(userService.listPushEnabledUserIds(List.of(2L))).thenReturn(Set.of());

        service.sendToUsers(List.of(1L, 2L, 3L), notification);

        verify(userService).listPushEnabledUserIds(List.of(2L));
        verifyNoInteractions(pushSender);
        verify(repository, never()).deleteAllInBatch(any());
    }

}
