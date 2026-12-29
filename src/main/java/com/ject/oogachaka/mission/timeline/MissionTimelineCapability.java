package com.ject.oogachaka.mission.timeline;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.family.dto.FamilyResponse;
import com.ject.oogachaka.mission.dto.MissionTextRequest;
import com.ject.oogachaka.mission.dto.MissionTimelineItem;
import com.ject.oogachaka.mission.dto.MissionTimelineResponse;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.repository.MissionTimelineRepository;
import com.ject.oogachaka.mission.service.MissionConversationService;
import com.ject.oogachaka.mission.service.MissionTimelineStreamService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.PostPersist;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.List;

/** 앱·DB를 시작하지 않고 실제 문자·조회·이력 기록 경로를 해석한 뒤에만 호환 버전을 제공한다. */
public final class MissionTimelineCapability {

    private MissionTimelineCapability() {
    }

    public static String version() {
        try {
            var lookup = MethodHandles.publicLookup();
            lookup.findVirtual(MissionConversationService.class, "sendText",
                MethodType.methodType(MissionTimelineItem.class, Long.class, Long.class, MissionTextRequest.class));
            lookup.findVirtual(MissionConversationService.class, "list",
                MethodType.methodType(MissionTimelineResponse.class, Long.class, Long.class, String.class, Integer.class));
            lookup.findVirtual(MissionTimelineRepository.class, "insertText",
                MethodType.methodType(MissionTimelineItem.class, Long.class, Long.class, FamilyRole.class, String.class, String.class));
            lookup.findVirtual(MissionTimelineRepository.class, "listAfter",
                MethodType.methodType(List.class, Long.class, long.class, int.class));
            lookup.findVirtual(MissionTimelineRepository.class, "appendHistory",
                MethodType.methodType(void.class, MissionHistory.class));
            lookup.findVirtual(MissionHistoryTimelineListener.class, "record",
                MethodType.methodType(void.class, MissionHistory.class));
            lookup.findVirtual(MissionTimelineStreamService.class, "subscribe", MethodType.methodType(void.class,
                Long.class, Long.class, String.class, String.class, String.class, HttpServletRequest.class, HttpServletResponse.class));
            lookup.findVirtual(MissionTimelineItem.class, "withSenderNickname",
                MethodType.methodType(MissionTimelineItem.class, String.class));
            lookup.findVirtual(FamilyService.class, "getMyFamily", MethodType.methodType(FamilyResponse.class, Long.class));
            EntityListeners listeners = MissionHistory.class.getAnnotation(EntityListeners.class);
            if (listeners == null || Arrays.stream(listeners.value()).noneMatch(type -> type == MissionHistoryTimelineListener.class)
                || !MissionHistoryTimelineListener.class.getMethod("record", MissionHistory.class).isAnnotationPresent(PostPersist.class)) {
                throw new IllegalStateException("미션 이력과 타임라인 기록의 연결이 없습니다.");
            }
            return "mission-text-timeline-v1";
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("실제 미션 문자·이력 기록 구현을 확인하지 못했습니다.", failure);
        }
    }
}
