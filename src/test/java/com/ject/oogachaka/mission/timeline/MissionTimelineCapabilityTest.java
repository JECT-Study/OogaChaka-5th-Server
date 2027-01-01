package com.ject.oogachaka.mission.timeline;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Spring 컨텍스트·DB·외부 서비스 없이 실제 구현 메서드와 이력 훅을 해석한다. */
class MissionTimelineCapabilityTest {

    // 앱과 DB 없이 구체 문자·이력·실시간 구현을 해석한 경우에만 호환 버전을 제공한다.
    @Test
    void 앱과_DB를_시작하지_않고_실제_기록_구현에_연결된_버전을_제공한다() {
        assertThat(MissionTimelineCapability.version()).isEqualTo("mission-text-timeline-v1");
    }
}
