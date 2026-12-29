package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** JDBC 조회 결과를 대체해 최초 설치의 거절 경계만 검사한다. 실제 이관·재기동 검증은 아니다. */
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

    // 빈 DB와 선행 표만 생성됐으나 미션·이력이 없는 설치는 행을 쓰지 않고 통과한다.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void 최초_설치에는_미션과_이력이_없어야_한다(boolean predecessorTables) throws Exception {
        var connection = connection(predecessorTables, Set.of());
        MissionTimelineSchemaInspection.verifyFreshInstall(connection);
        verify(connection, never()).commit();
    }

    // 최초 V15 전에 어느 한 표에라도 업무 행이 있으면 과거 데이터를 누락한 채 적용하지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {"mission", "mission_hist"})
    void 기존_업무_행이_있으면_첫_적용을_거절한다(String nonempty) throws Exception {
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.verifyFreshInstall(connection(true, Set.of(nonempty))))
            .isInstanceOf(IllegalStateException.class);
    }

    // 권한 부족 등으로 비어 있음을 읽지 못한 경우를 빈 DB라고 추정하지 않는다.
    @Test
    void 행_유무_판정_실패는_통과시키지_않는다() throws Exception {
        var connection = mock(Connection.class);
        when(connection.createStatement()).thenThrow(new SQLException("검증용 조회 거절"));
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.verifyFreshInstall(connection))
            .isInstanceOf(SQLException.class);
    }

    private Connection connection(boolean tables, Set<String> nonempty) throws Exception {
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenAnswer(invocation -> {
            String query = invocation.getArgument(0);
            boolean found;
            if (query.startsWith("SELECT 1 FROM information_schema.tables ")) found = tables;
            else if (query.equals("SELECT 1 FROM mission LIMIT 1")) found = nonempty.contains("mission");
            else if (query.equals("SELECT 1 FROM mission_hist LIMIT 1")) found = nonempty.contains("mission_hist");
            else throw new SQLException("검증 범위 밖 조회");
            var rows = mock(ResultSet.class);
            when(rows.next()).thenReturn(found);
            return rows;
        });
        return connection;
    }
}
