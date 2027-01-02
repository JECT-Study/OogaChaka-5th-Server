package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** 실제 DB 없이 앱 직접 기동의 검사 선행·실패 시 migrate 미호출을 확인한다. */
class MissionSchemaMigrationConfigTest {
    // 직접 기동에서 부분 이관·대상 불일치·기록 오류 판정은 Flyway의 쓰기를 호출하기 전에 중단한다.
    @Test
    void 직접_기동의_검사_실패는_이관을_호출하지_않는다() throws Exception {
        DataSource app = mock(DataSource.class);
        Flyway flyway = mock(Flyway.class);
        try (var inspection = mockStatic(MissionSchemaProbeCommand.class)) {
            inspection.when(() -> MissionSchemaProbeCommand.inspect(app, flyway))
                .thenThrow(new IllegalStateException("확인 불가"));
            assertThatThrownBy(() -> MissionSchemaMigrationConfig.migrateAfterInspection(app, flyway))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("기동을 중단");
            verify(flyway, never()).migrate();
        }
    }

    // 같은 판별이 정상 첫 전환 또는 완료 재기동을 허용한 뒤에만 원래 Flyway 이관을 한 번 호출한다.
    @Test
    void 직접_기동은_허용_판별_뒤에만_이관한다() throws Exception {
        DataSource app = mock(DataSource.class);
        Flyway flyway = mock(Flyway.class);
        try (var inspection = mockStatic(MissionSchemaProbeCommand.class)) {
            inspection.when(() -> MissionSchemaProbeCommand.inspect(app, flyway)).thenReturn("pre-v13");
            MissionSchemaMigrationConfig.migrateAfterInspection(app, flyway);
            inspection.verify(() -> MissionSchemaProbeCommand.inspect(app, flyway));
            verify(flyway).migrate();
        }
    }
}
