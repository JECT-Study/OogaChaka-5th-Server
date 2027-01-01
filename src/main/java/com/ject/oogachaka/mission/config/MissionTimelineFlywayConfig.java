package com.ject.oogachaka.mission.config;

import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Flyway 기본값의 미래 이력 무시를 해제한다. 별도 기동 전 검사를 복제하거나 대체하지 않는다. */
@Configuration(proxyBeanMethods = false)
public class MissionTimelineFlywayConfig {

    @Bean
    FlywayConfigurationCustomizer missionTimelineStrictHistory() {
        return configuration -> configuration.ignoreMigrationPatterns("*:pending").validateOnMigrate(true);
    }
}
