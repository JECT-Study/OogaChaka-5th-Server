package com.ject.oogachaka.global.config;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

@Configuration
@EnableJpaAuditing(dateTimeProviderRef = JpaConfig.UTC_DATE_TIME_PROVIDER)
public class JpaConfig {

    static final String UTC_DATE_TIME_PROVIDER = "utcDateTimeProvider";

    /**
     * createdAt·updatedAt을 JVM 기본 시간대와 무관하게 UTC LocalDateTime으로 남긴다.
     * 이력 응답과 기간 조회가 저장값을 UTC로 읽으므로 기준을 맞춘다. Clock 빈이 없으면 시스템 UTC 시계를 쓴다.
     */
    @Bean(UTC_DATE_TIME_PROVIDER)
    public DateTimeProvider utcDateTimeProvider(ObjectProvider<Clock> clockProvider) {
        Clock clock = clockProvider.getIfAvailable(Clock::systemUTC);
        return () -> Optional.of(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
    }
}
