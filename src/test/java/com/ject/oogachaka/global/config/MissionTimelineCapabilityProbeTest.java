package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.util.Collections;
import org.junit.jupiter.api.Test;

class MissionTimelineCapabilityProbeTest {
    // 제공자가 없는 이전 이미지와 정확한 선택적 제공자의 응답을 구분한다.
    @Test
    void 없는_제공자는_호환을_주장하지_않는다() {
        assertThat(MissionTimelineCapabilityProbe.inspect(getClass().getClassLoader(), "missing.fixture.Provider")).isNull();
        assertThat(MissionTimelineCapabilityProbe.inspect(getClass().getClassLoader(), Good.class.getName()))
            .isEqualTo("mission-text-timeline-v1");
    }

    // 잘못된 버전·형식·호출 실패를 승인된 기능으로 간주하지 않고 하위 예외도 노출하지 않는다.
    @Test
    void 다른_버전과_조회_실패는_거절한다() {
        for (Class<?> type : new Class<?>[] {Wrong.class, WrongType.class, Instance.class, Failure.class}) {
            assertThatThrownBy(() -> MissionTimelineCapabilityProbe.inspect(getClass().getClassLoader(), type.getName()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("호환 버전").hasNoCause();
        }
    }

    // 같은 이름의 클래스가 여러 리소스에 있으면 선택 순서로 실행 기능을 결정하지 않는다.
    @Test
    void 중복_제공자는_거절한다() throws Exception {
        URL location = new URL("file:/fixture.class");
        ClassLoader loader = new ClassLoader(getClass().getClassLoader()) {
            @Override
            public java.util.Enumeration<URL> getResources(String name) {
                return Collections.enumeration(java.util.List.of(location, location));
            }
        };
        assertThatThrownBy(() -> MissionTimelineCapabilityProbe.inspect(loader, Good.class.getName()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("호환 버전");
    }

    public static class Good {
        public static String version() { return "mission-text-timeline-v1"; }
    }

    public static class Wrong {
        public static String version() { return "other"; }
    }

    public static class WrongType {
        public static int version() { return 1; }
    }

    public static class Instance {
        public String version() { return "mission-text-timeline-v1"; }
    }

    public static class Failure {
        public static String version() { throw new IllegalStateException("fixture"); }
    }
}
