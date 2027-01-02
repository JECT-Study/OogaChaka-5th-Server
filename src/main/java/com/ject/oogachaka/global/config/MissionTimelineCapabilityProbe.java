package com.ject.oogachaka.global.config;

import java.lang.reflect.Modifier;

/** 같은 불변 이미지의 선택적 기능 제공자를 조회하며 환경 변수나 라벨로 대신하지 않는다. */
final class MissionTimelineCapabilityProbe {
    static final String VERSION = "mission-text-timeline-v1";
    private static final String PROVIDER = "com.ject.oogachaka.mission.timeline.MissionTimelineCapability";

    private MissionTimelineCapabilityProbe() { }

    static String inspect(ClassLoader loader) {
        return inspect(loader, PROVIDER);
    }

    static String inspect(ClassLoader loader, String provider) {
        try {
            var resources = loader.getResources(provider.replace('.', '/') + ".class");
            if (!resources.hasMoreElements()) return null;
            resources.nextElement();
            if (resources.hasMoreElements()) throw new IllegalStateException();
            Class<?> type = Class.forName(provider, false, loader);
            var method = type.getDeclaredMethod("version");
            if (!Modifier.isPublic(type.getModifiers()) || !Modifier.isPublic(method.getModifiers())
                || !Modifier.isStatic(method.getModifiers()) || method.getReturnType() != String.class) {
                throw new IllegalStateException();
            }
            Object version = method.invoke(null);
            if (!VERSION.equals(version)) throw new IllegalStateException();
            return VERSION;
        } catch (Exception | LinkageError failure) {
            // 제공자 예외·경로·연결 정보를 기동 또는 배포 로그로 전달하지 않는다.
            throw new IllegalStateException("타임라인 실행 기능의 호환 버전을 입증하지 못했습니다.");
        }
    }
}
