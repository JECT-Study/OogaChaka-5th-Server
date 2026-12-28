package com.ject.oogachaka.global.config;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** 배포 스크립트를 우회한 앱 기동에서도 Flyway 첫 이관 쓰기 전에 같은 DB 상태를 확인한다. */
@Configuration(proxyBeanMethods = false)
public class MissionSchemaMigrationConfig {
    @Bean
    FlywayMigrationStrategy missionSchemaMigrationStrategy(DataSource dataSource, Environment environment, Flyway requiredFlyway) {
        if (!environment.getProperty("spring.flyway.enabled", Boolean.class, true)
            || environment.getProperty("spring.flyway.out-of-order", Boolean.class, false)) {
            throw new IllegalStateException("미션 이관 검증을 비활성화하거나 순서를 우회할 수 없습니다.");
        }
        return flyway -> migrateAfterInspection(dataSource, flyway);
    }

    static void migrateAfterInspection(DataSource dataSource, Flyway flyway) {
        try (var transition = MissionSchemaProbeCommand.lockTransition(flyway)) {
            try {
                MissionSchemaProbeCommand.inspect(dataSource, flyway);
            } catch (Exception failure) {
                // 연결 문자열을 포함한 하위 예외를 기동 로그에 전파하지 않는다.
                throw new IllegalStateException("실제 대상 DB 또는 안전한 미션 이관 상태를 입증하지 못해 기동을 중단합니다.");
            }
            flyway.migrate();
        }
    }
}
