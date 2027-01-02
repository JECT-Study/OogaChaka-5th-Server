package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;

class MissionMigrationVersionTest {
    // 소품 13만 성공한 DB는 미션 정책 이전이며 옛 미션 13은 같은 상태로 인정하지 않는다.
    @Test
    void 소품_성공과_옛_미션_번호를_구분한다() {
        assertThat(classify(Map.of("13", row(MissionMigrationContract.SEED, 14)), false)).isEqualTo("pre-v13");
        var old = new MissionSchemaProbeCommand.Applied(14, "V13__add_mission_policy_and_soft_delete.sql",
            "add mission policy and soft delete", "SQL", -402479756, true);
        assertThatThrownBy(() -> classify(Map.of("13", old), false)).isInstanceOf(IllegalStateException.class);
    }

    // 정상 재기동은 네 메타데이터와 성공 및 상대 순서를 모두 확인하고 값을 초기화하지 않는다.
    @Test
    void 완료_이력의_각_필드와_적용_순서를_검사한다() {
        Map<String, MissionSchemaProbeCommand.Applied> valid = complete();
        assertThat(classify(valid, true)).isEqualTo("complete");
        var a = valid.get("13.0.1");
        for (var bad : java.util.List.of(
            new MissionSchemaProbeCommand.Applied(a.rank(), "wrong.sql", a.description(), a.type(), a.checksum(), true),
            new MissionSchemaProbeCommand.Applied(a.rank(), a.script(), "wrong", a.type(), a.checksum(), true),
            new MissionSchemaProbeCommand.Applied(a.rank(), a.script(), a.description(), "BASELINE", a.checksum(), true),
            new MissionSchemaProbeCommand.Applied(a.rank(), a.script(), a.description(), a.type(), 0, true),
            new MissionSchemaProbeCommand.Applied(a.rank(), a.script(), a.description(), a.type(), a.checksum(), false),
            row(MissionMigrationContract.POLICY, 17))) {
            var changed = new HashMap<>(valid); changed.put("13.0.1", bad);
            assertThatThrownBy(() -> classify(changed, true)).isInstanceOf(IllegalStateException.class);
        }
        var missing = new HashMap<>(valid); missing.remove("13.0.1");
        assertThatThrownBy(() -> classify(missing, true)).isInstanceOf(IllegalStateException.class);
        var early = new HashMap<>(valid); early.put("14", row(MissionMigrationContract.ACCOUNT, 15));
        assertThatThrownBy(() -> classify(early, true)).isInstanceOf(IllegalStateException.class);
    }

    // 새 이력이 없어도 정책 컬럼이 남으면 첫 전환을 재실행하지 않는다.
    @Test
    void 소품_이력과_부분_정책_구조를_새_설치로_혼동하지_않는다() {
        assertThatThrownBy(() -> classify(Map.of("13", row(MissionMigrationContract.SEED, 14)), true))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> classify(Map.of("13.1", row(MissionMigrationContract.CONDITION, 16)), false))
            .isInstanceOf(IllegalStateException.class);
    }

    // 숫자 구간의 실제 Flyway 비교를 사용하며 13.0 별칭은 새 버전이 아니다.
    @Test
    void 정규화와_순서는_문자열_정렬로_대체하지_않는다() {
        assertThat(MigrationVersion.fromVersion("13_0")).isEqualTo(MigrationVersion.fromVersion("13"));
        assertThat(MigrationVersion.fromVersion("13_0_1")).isGreaterThan(MigrationVersion.fromVersion("13"))
            .isLessThan(MigrationVersion.fromVersion("13_1"));
        assertThat(MigrationVersion.fromVersion("13_1")).isLessThan(MigrationVersion.fromVersion("14"));
    }

    // 소품의 성공 이력도 체크섬과 설명·유형이 정확해야 첫 전환에 사용할 수 있다.
    @Test
    void 소품_메타데이터_불일치와_조건_버전_단독은_차단한다() {
        var seed = row(MissionMigrationContract.SEED, 14);
        for (var bad : java.util.List.of(
            new MissionSchemaProbeCommand.Applied(14, seed.script(), "wrong", "SQL", seed.checksum(), true),
            new MissionSchemaProbeCommand.Applied(14, seed.script(), seed.description(), "SQL", 0, true),
            new MissionSchemaProbeCommand.Applied(14, seed.script(), seed.description(), "BASELINE", seed.checksum(), true))) {
            assertThatThrownBy(() -> classify(Map.of("13", bad), false)).isInstanceOf(IllegalStateException.class);
        }
    }

    private Map<String, MissionSchemaProbeCommand.Applied> complete() {
        return Map.of("13", row(MissionMigrationContract.SEED, 14), "13.0.1", row(MissionMigrationContract.POLICY, 15),
            "13.1", row(MissionMigrationContract.CONDITION, 16));
    }
    private MissionSchemaProbeCommand.Applied row(MissionMigrationContract.Spec spec, int rank) {
        return MissionMigrationFixtures.applied(spec, rank);
    }
    private String classify(Map<String, MissionSchemaProbeCommand.Applied> rows, boolean policy) {
        return MissionSchemaProbeCommand.classify(new MissionSchemaProbeCommand.Snapshot(true, true,
            policy ? MissionSchemaProbeCommand.POLICY_COLUMNS : Set.of(), policy, rows, false, policy, policy, false, true));
    }
}
