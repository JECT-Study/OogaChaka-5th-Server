package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/** JPA 감사 시각이 JVM 기본 시간대와 무관하게 UTC로 채워지는지 검증한다. DB 없이 DateTimeProvider 빈만 확인한다. */
class JpaConfigTest {

    // JVM 기본 시간대가 KST여도 감사 시각은 UTC 현재 시각이고, KST 현재 시각과는 9시간 차이 나야 한다.
    @Test
    void providesUtcNowEvenWhenDefaultTimeZoneIsSeoul() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        try {
            DateTimeProvider provider = new JpaConfig().utcDateTimeProvider(
                new StaticListableBeanFactory().getBeanProvider(Clock.class));

            LocalDateTime provided = (LocalDateTime) provider.getNow().orElseThrow();

            assertThat(provided).isCloseTo(LocalDateTime.now(ZoneOffset.UTC), within(5, ChronoUnit.SECONDS));
            assertThat(ChronoUnit.SECONDS.between(provided, LocalDateTime.now()))
                .isCloseTo(9 * 60 * 60L, within(5L));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    // Clock 빈이 있으면 그 시계의 순간을 쓰되, 시계의 시간대와 무관하게 UTC 날짜·시각으로 바꾼다.
    @Test
    void usesClockBeanWhenPresent() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-31T15:30:00Z"), ZoneId.of("Asia/Seoul"));
        DateTimeProvider provider = new JpaConfig().utcDateTimeProvider(
            new StaticListableBeanFactory(Map.of("authClock", clock)).getBeanProvider(Clock.class));

        assertThat(provider.getNow()).contains(LocalDateTime.parse("2026-10-31T15:30:00"));
    }

    // @EnableJpaAuditing이 가리키는 이름과 UTC DateTimeProvider 빈 이름이 같아야 감사에 실제로 쓰인다.
    @Test
    void auditingReferencesUtcDateTimeProviderBean() throws NoSuchMethodException {
        String ref = JpaConfig.class.getAnnotation(EnableJpaAuditing.class).dateTimeProviderRef();
        Bean bean = JpaConfig.class
            .getMethod("utcDateTimeProvider", ObjectProvider.class)
            .getAnnotation(Bean.class);

        assertThat(bean.value()).containsExactly(ref);
    }
}
