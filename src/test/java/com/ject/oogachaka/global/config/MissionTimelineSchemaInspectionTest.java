package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MissionTimelineSchemaInspectionTest {
    // 제공자만 또는 SQL만 있는 이미지를 허용하지 않고 둘 다 없는 기존 경로는 유지한다.
    @Test
    void 승인_리소스와_실행_기능은_함께_필요하다() {
        MissionTimelineSchemaInspection.validateCapabilityPair(false, false, null, null);
        MissionTimelineSchemaInspection.validateCapabilityPair(true, true, "mission-text-timeline-v1", 1170336307);
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.validateCapabilityPair(false, false, "mission-text-timeline-v1", null))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.validateCapabilityPair(true, true, null, 1170336307))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.validateCapabilityPair(true, false, "mission-text-timeline-v1", 1170336307))
            .isInstanceOf(IllegalStateException.class);
    }

    // MySQL이 덧붙이는 식 괄호·식별자 인용·문자셋 표기는 제약의 의미를 바꾸지 않는다.
    @Test
    void 표현_형식만_다른_같은_제약은_대조한다() {
        assertThat(canonical("((`sequence_no` > 0))")).isEqualTo(canonical("sequence_no > 0"));
        assertThat(canonical("(`sender_role` in (_ascii'PARENT',_ascii'CHILD'))"))
            .isEqualTo(canonical("sender_role IN ('PARENT', 'CHILD')"));
        assertThat(canonical("((char_length(`text`) between 1 and 1000) and (`history_id` is null))"))
            .isEqualTo(canonical("CHAR_LENGTH(text) BETWEEN 1 AND 1000 AND history_id IS NULL"));
    }

    // 논리 결합 순서·경계·리터럴 대소문자는 괄호를 모두 지우는 방식으로 같다고 처리하지 않는다.
    @Test
    void 제약의_실제_의미가_다르면_같게_정규화하지_않는다() {
        assertThat(canonical("(a=1 AND b=2) OR c=3")).isNotEqualTo(canonical("a=1 AND (b=2 OR c=3)"));
        assertThat(canonical("sequence_no > 0")).isNotEqualTo(canonical("sequence_no >= 0"));
        assertThat(canonical("kind='HISTORY'")).isNotEqualTo(canonical("kind='history'"));
    }

    // 해석하지 못하는 식이나 괄호 누락을 승인 제약으로 간주하지 않는다.
    @Test
    void 미확인_제약_형식은_거절한다() {
        for (String value : new String[] {"", "(a=1", "a + 1 > 0", "a=1; SELECT 1"}) {
            assertThatThrownBy(() -> canonical(value)).isInstanceOf(IllegalStateException.class);
        }
    }

    // 식이 같아도 미강제·누락 상태를 정상 CHECK로 승인하지 않는다.
    @Test
    void 미강제_제약은_거절한다() {
        assertThat(MissionTimelineSchemaInspection.canonicalEnforcedCheck("sequence_no > 0", "YES"))
            .isEqualTo(canonical("sequence_no > 0"));
        for (String enforced : new String[] {null, "NO", ""}) {
            assertThatThrownBy(() -> MissionTimelineSchemaInspection.canonicalEnforcedCheck("sequence_no > 0", enforced))
                .isInstanceOf(IllegalStateException.class);
        }
    }

    // 직접 입증한 대상 범위의 TRIGGER 권한만 가시성 근거로 삼고 역할·다른 DB·일부 표는 추정하지 않는다.
    @Test
    void 트리거_가시성의_대상_범위를_입증한다() {
        assertThat(visible("GRANT ALL PRIVILEGES ON *.* TO `fixture`@`localhost`")).isTrue();
        assertThat(visible("GRANT SELECT, TRIGGER ON `db_a`.* TO `fixture`@`localhost`")).isTrue();
        assertThat(visible("GRANT TRIGGER ON `db_b`.* TO `fixture`@`localhost`")).isFalse();
        assertThat(visible("GRANT TRIGGER ON `db_a`.`mission_hist` TO `fixture`@`localhost`")).isFalse();
        assertThat(visible("GRANT `role`@`localhost` TO `fixture`@`localhost`")).isFalse();
        assertThat(visible("GRANT SELECT ON `db_a`.* TO `fixture`@`localhost`")).isFalse();
    }

    private boolean visible(String grant) {
        return MissionTimelineSchemaInspection.visibleTriggerScope(java.util.List.of(grant), "db_a");
    }

    // 풀의 자동 커밋이 꺼져 있어도 검사 소유의 읽기만 원복하고 원래 모드를 바꾸거나 커밋하지 않는다.
    @Test
    void 자동_커밋_해제_연결도_읽기_스냅샷으로_검사한다() throws Exception {
        var connection = org.mockito.Mockito.mock(java.sql.Connection.class);
        var statement = org.mockito.Mockito.mock(java.sql.Statement.class);
        var rows = org.mockito.Mockito.mock(java.sql.ResultSet.class);
        org.mockito.Mockito.when(connection.getAutoCommit()).thenReturn(false);
        org.mockito.Mockito.when(connection.getTransactionIsolation()).thenReturn(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        org.mockito.Mockito.when(connection.createStatement()).thenReturn(statement);
        org.mockito.Mockito.when(statement.executeQuery(org.mockito.ArgumentMatchers.anyString())).thenReturn(rows);
        org.mockito.Mockito.when(rows.next()).thenReturn(false);
        MissionTimelineSchemaInspection.verifyRecentSnapshot(connection);
        org.mockito.Mockito.verify(connection, org.mockito.Mockito.times(2)).rollback();
        org.mockito.Mockito.verify(connection, org.mockito.Mockito.never()).commit();
        org.mockito.Mockito.verify(connection, org.mockito.Mockito.never()).setAutoCommit(org.mockito.ArgumentMatchers.anyBoolean());
        org.mockito.Mockito.verify(connection).setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        org.mockito.Mockito.verify(connection).setTransactionIsolation(java.sql.Connection.TRANSACTION_READ_COMMITTED);
    }

    private String canonical(String value) {
        return MissionTimelineSchemaInspection.canonicalCheck(value);
    }

    // 부모에도 존재하는 진입점에 같은 두 값을 주고 모드 0만 추가 관측해 논리 차이를 확인한다. 계정은 비민감 표본이다.
    @Test
    void 리터럴_밑줄의_DB_전체_권한은_모드_0에서만_대조한다() throws Exception {
        var grants = java.util.List.of("GRANT USAGE ON *.* TO 'redacted'", grant("`p6\\_jar`.*"));
        // 두 인자만으로는 모드를 입증하지 못한다. 이 기존 메서드는 부모와 후보 모두 엄격 비교를 유지한다.
        assertThat(MissionTimelineSchemaInspection.visibleTriggerScope(grants, "p6_jar")).isFalse();
        var fixture = visibility("p6_jar", grants, 0, "", false, false);
        assertThat(probeVisibility(fixture.connection())).isTrue();
        assertThat(fixture.events()).contains("MODE:execute", "MODE:close", "STATEMENT:close");
    }

    // 모드 1·NULL·행 부재·미확인 값에서는 모드 0의 해석을 사용하지 않는다.
    @Test
    void 모드가_0으로_입증되지_않으면_리터럴_해석을_거절한다() throws Exception {
        for (Integer mode : java.util.Arrays.asList(1, null, 2, -1)) {
            var fixture = visibility("p6_jar", java.util.List.of(grant("`p6\\_jar`.*")), mode, "", false, false);
            assertThat(probeVisibility(fixture.connection())).isFalse();
            assertThat(fixture.events()).contains("MODE:execute");
        }
        for (String failure : java.util.List.of("MODE_EMPTY", "MODE_EXTRA")) {
            var fixture = visibility("p6_jar", java.util.List.of(grant("`p6\\_jar`.*")), 0, failure, false, false);
            assertThat(probeVisibility(fixture.connection())).isFalse();
            assertThat(fixture.events()).contains("MODE:execute", "MODE:next", "MODE:close");
        }
    }

    // 적법한 전체 범위·정확한 이름·세 표 규칙은 추가 모드 조회에 의존하지 않는다. 표 범위에 DB 패턴 해석을 옮기지 않는다.
    @Test
    void 기존_전체와_세_표_권한은_유지하고_개별_표의_이스케이프는_해석하지_않는다() throws Exception {
        var exactTables = java.util.List.of(grant("`p6_jar`.`mission_hist`"), grant("`p6_jar`.`mission_timeline_counter`"),
            grant("`p6_jar`.`mission_timeline_item`"));
        for (var grants : java.util.List.of(java.util.List.of("GRANT ALL PRIVILEGES ON *.* TO 'redacted'"),
                java.util.List.of(grant("`p6_jar`.*")), exactTables)) {
            var fixture = visibility("p6_jar", grants, null, "MODE:execute", false, false);
            assertThat(probeVisibility(fixture.connection())).isTrue();
            assertThat(fixture.events()).doesNotContain("MODE:execute");
        }
        var escapedTables = java.util.List.of(grant("`p6\\_jar`.`mission_hist`"), grant("`p6\\_jar`.`mission_timeline_counter`"),
            grant("`p6\\_jar`.`mission_timeline_item`"));
        var fixture = visibility("p6_jar", escapedTables, 0, "", false, false);
        assertThat(probeVisibility(fixture.connection())).isFalse();
        assertThat(fixture.events()).contains("MODE:execute");
    }

    // 새 해석은 인용·스키마 전체·단 한 번의 밑줄 이스케이프만 비교하며 패턴 확장·재해독을 하지 않는다.
    @Test
    void 다른_DB와_패턴_잘못된_경계_중복_이스케이프는_거절한다() throws Exception {
        String[][] cases = {
            {"p6_jar", "`other`.*"}, {"p6Xjar", "`p6_jar`.*"}, {"p6_jar", "`p6%`.*"},
            {"p6_jar", "`prefixp6\\_jar`.*"}, {"p6_jar", "`p6\\_jarsuffix`.*"},
            {"p6_jar", "`p6\\\\_jar`.*"}, {"p6_jar", "`p6\\%jar`.*"}, {"p6_jar", "`p6\\`.*"},
            {"p6_jar", "p6\\_jar.*"}, {"p6_jar", "`p6\\_jar.*"}, {"p6_jar", "`p6\\_jar`.* extra"},
            {"p6_jar", "`p6\\_jar` . *"}, {"p6_jar", "`p6\\_jar`.*.*"}, {"p6_jar", "`p6\\_jar`.`*`"}
        };
        for (String[] value : cases) {
            var fixture = visibility(value[0], java.util.List.of(grant(value[1])), 0, "", false, false);
            assertThat(probeVisibility(fixture.connection())).as(value[1]).isFalse();
            assertThat(fixture.events()).contains("MODE:execute");
        }
        var quoted = visibility("p6_`jar", java.util.List.of(grant("`p6\\_``jar`.*")), 0, "", false, false);
        assertThat(probeVisibility(quoted.connection())).isTrue();
    }

    // 일부 표·역할만 부여·SELECT는 가시성 증거가 아니며 리터럴 표기만으로 권한 종류를 확대하지 않는다.
    @Test
    void 권한_종류와_표_범위가_부족하면_거절한다() throws Exception {
        for (var grants : java.util.List.of(java.util.List.<String>of(),
                java.util.List.of(grant("`p6_jar`.`mission_hist`")),
                java.util.List.of(grant("`p6_jar`.`mission_hist`"), grant("`p6_jar`.`mission_timeline_item`")),
                java.util.List.of("GRANT 'role' TO 'redacted'"),
                java.util.List.of("GRANT SELECT ON `p6\\_jar`.* TO 'redacted'"))) {
            var fixture = visibility("p6_jar", grants, 0, "", false, false);
            assertThat(probeVisibility(fixture.connection())).isFalse();
            assertThat(fixture.events()).contains("GRANTS:execute", "GRANTS:close");
        }
    }

    // SQL 실행·읽기·닫기 실패는 권한 0건이나 허용으로 바꾸지 않으며 해당 단계에 도달했음을 함께 단언한다.
    @Test
    void 조회와_닫기_오류는_가시성_허용으로_바꾸지_않는다() throws Exception {
        for (String failure : java.util.List.of("CREATE", "TIMEOUT", "DATABASE:execute", "DATABASE:next", "DATABASE:value", "DATABASE:close",
                "GRANTS:execute", "GRANTS:next", "GRANTS:value", "GRANTS:close", "MODE:execute", "MODE:next",
                "MODE:value", "MODE:null", "MODE:close", "STATEMENT:close")) {
            var fixture = visibility("p6_jar", java.util.List.of(grant("`p6\\_jar`.*")), 0, failure, false, false);
            assertThat(probeVisibility(fixture.connection())).as(failure).isFalse();
            assertThat(fixture.events()).contains(failure);
        }
        for (String failure : java.util.List.of("DATABASE_EMPTY", "DATABASE_NULL")) {
            var fixture = visibility("p6_jar", java.util.List.of(grant("`p6\\_jar`.*")), 0, failure, false, false);
            assertThat(probeVisibility(fixture.connection())).isFalse();
            assertThat(fixture.events()).contains("DATABASE:execute", "DATABASE:next").doesNotContain("GRANTS:execute");
        }
    }

    // 가시성 실패는 잔여 표에서 계속 차단하고 정상 가시성 뒤 실제 잔여 트리거가 있는 경우도 원래 검사에서 차단한다.
    @Test
    void 가시성_오류와_잔여_트리거의_거절을_유지한다() throws Exception {
        var unknown = visibility("p6_jar", java.util.List.of(grant("`p6\\_jar`.*")), 0, "MODE:execute", true, false);
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.inspect(unknown.connection(), withoutTimeline(), java.util.Map.of(), null))
            .isInstanceOf(IllegalStateException.class);
        assertThat(unknown.events()).contains("TABLES:execute", "MODE:execute").doesNotContain("TRIGGERS:execute");
        var residue = visibility("p6_jar", java.util.List.of(grant("`p6_jar`.*")), null, "", false, true);
        assertThatThrownBy(() -> MissionTimelineSchemaInspection.inspect(residue.connection(), withoutTimeline(), java.util.Map.of(), null))
            .isInstanceOf(IllegalStateException.class);
        assertThat(residue.events()).contains("TRIGGERS:execute");
    }

    private String grant(String scope) {
        return "GRANT TRIGGER ON " + scope + " TO 'redacted'";
    }

    private boolean probeVisibility(java.sql.Connection connection) throws Exception {
        // 부모에도 있는 같은 메서드를 호출해 후보 전용 오버로드의 컴파일 의존을 만들지 않는다.
        var method = MissionTimelineSchemaInspection.class.getDeclaredMethod("triggerVisibility", java.sql.Connection.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, connection);
    }

    private record VisibilityFixture(java.sql.Connection connection, java.util.List<String> events) { }

    private VisibilityFixture visibility(String database, java.util.List<String> grants, Integer mode,
                                         String failure, boolean tables, boolean triggers) throws Exception {
        var events = new java.util.ArrayList<String>();
        var connection = org.mockito.Mockito.mock(java.sql.Connection.class);
        var statement = org.mockito.Mockito.mock(java.sql.Statement.class);
        org.mockito.Mockito.when(connection.createStatement()).thenAnswer(call -> {
            event(events, "CREATE", failure); return statement;
        });
        org.mockito.Mockito.doAnswer(call -> { event(events, "TIMEOUT", failure); return null; })
            .when(statement).setQueryTimeout(org.mockito.ArgumentMatchers.anyInt());
        org.mockito.Mockito.doAnswer(call -> { event(events, "STATEMENT:close", failure); return null; }).when(statement).close();
        org.mockito.Mockito.when(statement.executeQuery(org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> {
            String query = call.getArgument(0), stage;
            java.util.List<String> values;
            if (query.equals("SELECT DATABASE()")) {
                stage = "DATABASE";
                values = failure.equals("DATABASE_EMPTY") ? java.util.List.of()
                    : java.util.Collections.singletonList(failure.equals("DATABASE_NULL") ? null : database);
            } else if (query.equals("SHOW GRANTS")) {
                stage = "GRANTS"; values = grants;
            } else if (query.equals("SELECT @@partial_revokes")) {
                stage = "MODE"; values = failure.equals("MODE_EMPTY") ? java.util.List.of()
                    : failure.equals("MODE_EXTRA") ? java.util.List.of("mode", "mode") : java.util.List.of("mode");
            } else if (query.contains("information_schema.tables")) {
                stage = "TABLES"; values = tables ? java.util.List.of("present") : java.util.List.of();
            } else if (query.contains("information_schema.triggers")) {
                stage = "TRIGGERS"; values = triggers ? java.util.List.of("present") : java.util.List.of();
            } else {
                throw new AssertionError("미지원 모의 조회");
            }
            event(events, stage + ":execute", failure);
            var rows = org.mockito.Mockito.mock(java.sql.ResultSet.class);
            var cursor = new java.util.concurrent.atomic.AtomicInteger(-1);
            org.mockito.Mockito.when(rows.next()).thenAnswer(next -> {
                event(events, stage + ":next", failure); return cursor.incrementAndGet() < values.size();
            });
            org.mockito.Mockito.when(rows.getString(1)).thenAnswer(value -> {
                event(events, stage + ":value", failure); return values.get(cursor.get());
            });
            org.mockito.Mockito.when(rows.getInt(1)).thenAnswer(value -> {
                event(events, stage + ":value", failure); return mode == null ? 0 : mode;
            });
            org.mockito.Mockito.when(rows.wasNull()).thenAnswer(value -> {
                event(events, stage + ":null", failure); return mode == null;
            });
            org.mockito.Mockito.doAnswer(close -> { event(events, stage + ":close", failure); return null; }).when(rows).close();
            return rows;
        });
        return new VisibilityFixture(connection, events);
    }

    private void event(java.util.List<String> events, String value, String failure) throws java.sql.SQLException {
        events.add(value);
        if (value.equals(failure)) throw new java.sql.SQLException("비민감 실패 표본");
    }

    private org.flywaydb.core.Flyway withoutTimeline() throws Exception {
        var flyway = org.mockito.Mockito.mock(org.flywaydb.core.Flyway.class);
        var configuration = org.mockito.Mockito.mock(org.flywaydb.core.api.configuration.Configuration.class);
        var loader = new ClassLoader(null) {
            @Override public java.util.Enumeration<java.net.URL> getResources(String name) {
                return java.util.Collections.emptyEnumeration();
            }
        };
        org.mockito.Mockito.when(flyway.getConfiguration()).thenReturn(configuration);
        org.mockito.Mockito.when(configuration.getClassLoader()).thenReturn(loader);
        var info = org.mockito.Mockito.mock(org.flywaydb.core.api.MigrationInfoService.class);
        org.mockito.Mockito.when(flyway.info()).thenReturn(info);
        var v13 = org.mockito.Mockito.mock(org.flywaydb.core.api.MigrationInfo.class);
        var v131 = org.mockito.Mockito.mock(org.flywaydb.core.api.MigrationInfo.class);
        org.mockito.Mockito.when(v13.getVersion()).thenReturn(org.flywaydb.core.api.MigrationVersion.fromVersion("13"));
        org.mockito.Mockito.when(v131.getVersion()).thenReturn(org.flywaydb.core.api.MigrationVersion.fromVersion("13.1"));
        org.mockito.Mockito.when(v13.getScript()).thenReturn("V13__add_mission_policy_and_soft_delete.sql");
        org.mockito.Mockito.when(v131.getScript()).thenReturn("V13_1__add_mission_condition_version.sql");
        org.mockito.Mockito.when(info.all()).thenReturn(new org.flywaydb.core.api.MigrationInfo[] {v13, v131});
        return flyway;
    }

}
