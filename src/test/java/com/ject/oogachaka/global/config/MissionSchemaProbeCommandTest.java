package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** JDBC·Flyway를 실행하지 않고 허용 상태와 실제 대상 선택의 조건을 검사한다. */
class MissionSchemaProbeCommandTest {
    // 빈 DB와 정책 컬럼·기록이 없는 기존 DB만 정상 첫 전환 후보가 된다.
    @Test
    void 검증된_새_DB와_이관_이전만_첫_전환을_허용한다() {
        assertThat(MissionSchemaProbeCommand.classify(snapshot(false, Set.of(), false, Map.of(), false, false, false, true)))
            .isEqualTo("fresh");
        assertThat(MissionSchemaProbeCommand.classify(snapshot(true, Set.of(), false,
            Map.of("12", new MissionSchemaProbeCommand.Applied(12, "V12__approved.sql", "approved", "SQL", 1, true)), false, false, false, true)))
            .isEqualTo("pre-v13");
    }

    // V13 선적용·부분 DDL·실패·체크섬 불일치·V14 먼저 적용은 자동 0 전환으로 우회하지 못한다.
    @Test
    void 부분_선적용과_확인_불가는_차단한다() {
        assertBlocked(snapshot(true, Set.of("category"), false, Map.of(), false, false, false, true));
        assertBlocked(snapshot(true, MissionSchemaProbeCommand.POLICY_COLUMNS, true,
            Map.of("13.0.1", v13()), false, false, false, true));
        assertBlocked(snapshot(true, Set.of(), false, Map.of("14", new MissionSchemaProbeCommand.Applied(14, "V14__other.sql", "other", "SQL", 1, true)), false, false, false, true));
        assertBlocked(snapshot(true, MissionSchemaProbeCommand.POLICY_COLUMNS, true, completed(), true, true, false, true));
        assertBlocked(snapshot(true, MissionSchemaProbeCommand.POLICY_COLUMNS, true, completed(), false, true, false, false));
        assertBlocked(snapshot(true, MissionSchemaProbeCommand.POLICY_COLUMNS, true, completed(), false, true, true, true));
    }

    // 완료된 동일 이관의 정상 재기동은 기존 양수를 다시 초기화하는 SQL 실행 없이 허용한다.
    @Test
    void 정상_완료_재기동은_값_초기화_없이_허용한다() {
        assertThat(MissionSchemaProbeCommand.classify(snapshot(true, MissionSchemaProbeCommand.POLICY_COLUMNS,
            true, completed(), false, true, false, true))).isEqualTo("complete");
    }

    // 기존 정책이 완성됐더라도 승인하지 않은 후속 이력은 상한만 늘려 일괄 허용하지 않는다.
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"15", "16"})
    void 미승인_후속_이력은_정상_기존_정책으로_우회하지_못한다(String version) {
        var applied = new java.util.HashMap<>(completed());
        applied.put("14", MissionMigrationFixtures.applied(MissionMigrationContract.ACCOUNT, 17));
        applied.put(version, new MissionSchemaProbeCommand.Applied(18, "V" + version + "__unapproved.sql", "unapproved", "SQL", 1, true));
        assertBlocked(snapshot(true, MissionSchemaProbeCommand.POLICY_COLUMNS, true,
            applied, false, true, false, true));
    }

    // 높은 우선순위의 설정이나 연결 정보 누락은 DB 접속을 시도하기 전 거절한다.
    @Test
    void 실제_설정을_입증할_수_없으면_접속하지_않는다() {
        assertThatThrownBy(() -> MissionSchemaProbeCommand.probe(Map.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionSchemaProbeCommand.probe(Map.of("JAVA_TOOL_OPTIONS", "-Dexample=true")))
            .isInstanceOf(IllegalStateException.class);
    }

    // 필수 연결 설정을 모두 갖춰도 지원하지 않는 해당 옵션 하나만으로 접속 전에 거절한다.
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"SPRING_FLYWAY_LOCATIONS", "SPRING_FLYWAY_TABLE"})
    void 미지원_옵션이_독립적인_거절_원인이다(String option) {
        var env = new java.util.HashMap<>(Map.of(
            "SPRING_DATASOURCE_URL", "jdbc:mysql://127.0.0.1:1/fixture",
            "SPRING_DATASOURCE_USERNAME", "fixture", "SPRING_DATASOURCE_PASSWORD", "fixture-only",
            "SPRING_FLYWAY_URL", "jdbc:mysql://127.0.0.1:1/fixture",
            "SPRING_FLYWAY_USER", "fixture", "SPRING_FLYWAY_PASSWORD", "fixture-only"));
        env.put(option, "unsupported-fixture");
        assertThatThrownBy(() -> MissionSchemaProbeCommand.probe(env)).isInstanceOf(IllegalStateException.class)
            .hasMessage("별도 프로브에서 지원하지 않는 연결·이관 설정");
    }

    private MissionSchemaProbeCommand.Snapshot snapshot(boolean mission, Set<String> columns, boolean index,
            Map<String, MissionSchemaProbeCommand.Applied> applied, boolean failed, boolean version,
            boolean invalid, boolean checksums) {
        return new MissionSchemaProbeCommand.Snapshot(mission, mission, columns, index, applied, failed,
            version, version, invalid, checksums);
    }

    // 기본 선택과 같은 DB의 명시적 선택은 허용하고 다른 기본·추가 스키마와 미상 대상은 거절한다.
    @Test
    void 유효_스키마는_연결_DB와_모두_같아야_한다() {
        MissionSchemaProbeCommand.validateTargetSchemas("db_a", null, new String[0], null);
        MissionSchemaProbeCommand.validateTargetSchemas("db_a", "db_a", new String[] {"db_a"}, null);
        MissionSchemaProbeCommand.validateTargetSchemas("db_a", null, new String[] {"db_a"}, null);
        assertThatThrownBy(() -> MissionSchemaProbeCommand.validateTargetSchemas("db_a", "db_b", new String[0], null))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionSchemaProbeCommand.validateTargetSchemas("db_a", null, new String[] {"db_b"}, null))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionSchemaProbeCommand.validateTargetSchemas("db_a", "db_a", new String[] {"db_a", "db_b"}, null))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionSchemaProbeCommand.validateTargetSchemas("db_a", "", new String[0], null))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionSchemaProbeCommand.validateTargetSchemas("db_a", null, null, null))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> MissionSchemaProbeCommand.validateTargetSchemas("db_a", null, new String[0], "USE db_b"))
            .isInstanceOf(IllegalStateException.class);
    }

    // 같은 연결·스키마여도 다른 이력 표나 판정 불가 설정으로 검사와 실제 이관을 분리하지 못한다.
    @Test
    void 유효_이력_표는_검사하는_표와_같아야_한다() {
        MissionSchemaProbeCommand.validateHistoryTable("flyway_schema_history");
        for (String table : new String[] {null, "", "alternate_history"}) {
            assertThatThrownBy(() -> MissionSchemaProbeCommand.validateHistoryTable(table))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("이력 표");
        }
    }

    private Map<String, MissionSchemaProbeCommand.Applied> completed() {
        return Map.of("13", MissionMigrationFixtures.applied(MissionMigrationContract.SEED, 14),
            "13.0.1", v13(), "13.1", MissionMigrationFixtures.applied(MissionMigrationContract.CONDITION, 16));
    }

    private MissionSchemaProbeCommand.Applied v13() {
        return MissionMigrationFixtures.applied(MissionMigrationContract.POLICY, 15);
    }

    private void assertBlocked(MissionSchemaProbeCommand.Snapshot snapshot) {
        assertThatThrownBy(() -> MissionSchemaProbeCommand.classify(snapshot)).isInstanceOf(IllegalStateException.class);
    }
}
