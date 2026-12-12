package com.ject.oogachaka.notification.service;

import com.ject.oogachaka.notification.enums.NotificationType;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

// 알림 문구와 앱이 화면 이동에 쓸 data. 새 알림은 정적 메서드를 추가한다.
public record PushNotification(String title, String body, Map<String, String> data) {

    private static final String PARENT_TITLE = "우가차차";
    private static final String CHILD_TITLE = "피엠핑";

    public static PushNotification missionCompletionRequested(String childNickname, Long missionId, String missionTitle) {
        return new PushNotification(PARENT_TITLE,
            childNickname + "님이 '" + missionTitle + "' 완료 인증을 보냈어요. 확인해주세요.",
            missionData(NotificationType.MISSION_COMPLETION_REQUESTED, missionId));
    }

    public static PushNotification missionRegistrationRequested(String childNickname, Long missionId, String missionTitle) {
        return new PushNotification(PARENT_TITLE,
            childNickname + "님이 '" + missionTitle + "' 미션을 요청했어요. 내용을 확인해주세요.",
            missionData(NotificationType.MISSION_REGISTRATION_REQUESTED, missionId));
    }

    public static PushNotification missionCreated(Long missionId) {
        return new PushNotification(CHILD_TITLE, "왔어요~ 왔어! 새로운 미션이 왔어요~~",
            missionData(NotificationType.MISSION_CREATED, missionId));
    }

    public static PushNotification missionRegistrationApproved(Long missionId, String missionTitle) {
        return new PushNotification(CHILD_TITLE, "수락 성공!! 내가 제안한 '" + missionTitle + "' 미션 부모님이 승인하셨어용! 바로 고고!",
            missionData(NotificationType.MISSION_REGISTRATION_APPROVED, missionId));
    }

    public static PushNotification missionRegistrationRejected(Long missionId) {
        return new PushNotification(CHILD_TITLE, "아쉽지만 ㅠㅠ 수락 실패… 이유를 보러 가볼까요?",
            missionData(NotificationType.MISSION_REGISTRATION_REJECTED, missionId));
    }

    public static PushNotification missionCompletionApproved(Long missionId) {
        return new PushNotification(CHILD_TITLE, "미션 완료! 성공~~ 정말 대단해!!!! ",
            missionData(NotificationType.MISSION_COMPLETION_APPROVED, missionId));
    }

    public static PushNotification missionCompletionRejected(Long missionId) {
        return new PushNotification(CHILD_TITLE, "아쉽게 미션 실패ㅠㅠ… 다시 한번 더 도전하러 가볼까요???",
            missionData(NotificationType.MISSION_COMPLETION_REJECTED, missionId));
    }

    public static PushNotification missionDeadlineApproaching(Long missionId) {
        String body = ThreadLocalRandom.current().nextBoolean()
            ? "미션 시간이 얼마 안 남았는데 잊은건 아니지..? ㅠㅠㅠㅠ"
            : "미션 시간 얼마 안 남았어요. 당장 달려가볼깡?";
        return new PushNotification(CHILD_TITLE, body, missionData(NotificationType.MISSION_DEADLINE_APPROACHING, missionId));
    }

    private static Map<String, String> missionData(NotificationType type, Long missionId) {
        return Map.of("type", type.name(), "missionId", missionId.toString());
    }
}
