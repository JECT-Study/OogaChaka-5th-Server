package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationInfoService;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.Test;

/** 리소스·JDBC를 대체해 승인 원본과 자동 판별의 경계를 검사한다. 실제 이관·재기동 검증은 아니다. */
class MissionTimelineFreshInstallTest {
    // 새 계산 체크섬 하나만 허용하고 과거 두 원본·변조·누락 기록을 병행 허용하지 않는다.
    @Test
    void 빈_DB_원본만_이관_대상으로_허용한다() {
        String script = "V15__add_mission_text_timeline.sql";
        MissionTimelineSchemaInspection.validateResolvedMigration(script, 512318458);
        for (Integer checksum : new Integer[] {632421926, -1780045290, 512318459, null}) {
            assertThatThrownBy(() -> MissionTimelineSchemaInspection.validateResolvedMigration(script, checksum))
                .isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.validateResolvedMigration("V15__other.sql", 512318458))
            .isInstanceOf(IllegalStateException.class);
    }

    // 첫 설치의 행 부재 점검을 자동 판별에 넣지 않는다. 업무 표 조회를 시도하면 실패하는 경계다.
    @Test
    void 대기_판별은_업무_행_부재를_조회하지_않는다() throws Exception {
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenAnswer(invocation -> {
            String query = invocation.getArgument(0);
            var rows = mock(ResultSet.class);
            if (query.equals("SELECT DATABASE()")) {
                when(rows.next()).thenReturn(true, false);
                when(rows.getString(1)).thenReturn("fixture");
            } else if (query.equals("SHOW GRANTS")) {
                when(rows.next()).thenReturn(true, false);
                when(rows.getString(1)).thenReturn("GRANT SELECT, TRIGGER ON `fixture`.* TO `fixture`@`localhost`");
            } else if ((query.startsWith("SELECT 1 FROM information_schema.tables ")
                    && query.contains("table_name IN ('mission_timeline_counter','mission_timeline_item')"))
                    || query.startsWith("SELECT 1 FROM information_schema.triggers ")) {
                when(rows.next()).thenReturn(false);
            } else throw new SQLException("자동 판별에서 업무 행 부재를 조회할 수 없음");
            return rows;
        });
        var flyway = mock(Flyway.class);
        var configuration = mock(Configuration.class);
        var information = mock(MigrationInfoService.class);
        ClassLoader loader = getClass().getClassLoader();
        when(flyway.getConfiguration()).thenReturn(configuration);
        when(configuration.getClassLoader()).thenReturn(loader);
        when(flyway.info()).thenReturn(information);
        MigrationInfo[] migrations = {
            migration("13", "V13__add_mission_policy_and_soft_delete.sql", -402479756),
            migration("13.1", "V13_1__add_mission_condition_version.sql", 633094205),
            migration("14", "V14__fixture.sql", 1170336307),
            migration("15", "V15__add_mission_text_timeline.sql", 512318458)
        };
        when(information.all()).thenReturn(migrations);
        try (var resources = mockStatic(MissionTimelineSchemaInspection.class, CALLS_REAL_METHODS)) {
            resources.when(() -> MissionTimelineSchemaInspection.approvedResource(loader)).thenReturn(true);
            var state = MissionTimelineSchemaInspection.inspect(connection, flyway, Map.of(), "mission-text-timeline-v1");
            assertThat(state.status()).isEqualTo("pending");
        }
    }

    private MigrationInfo migration(String version, String script, int checksum) {
        var migration = mock(MigrationInfo.class);
        when(migration.getVersion()).thenReturn(MigrationVersion.fromVersion(version));
        when(migration.getScript()).thenReturn(script);
        when(migration.getChecksum()).thenReturn(checksum);
        return migration;
    }
}
