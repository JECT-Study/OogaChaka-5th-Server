package com.ject.oogachaka.global.config;

import java.util.List;
import java.util.Objects;
import org.flywaydb.core.api.MigrationInfo;

/** 공개 SQL 바이트와 이력을 분리해 소품과 미션의 같은 번호를 혼동하지 않는다. */
final class MissionMigrationContract {
    record Spec(String version, String script, String description, int checksum, String sha256) {
        boolean matches(MissionSchemaProbeCommand.Applied actual) {
            return actual != null && actual.rank() > 0 && actual.success() && "SQL".equals(actual.type())
                && script.equals(actual.script()) && description.equals(actual.description())
                && Objects.equals(checksum, actual.checksum());
        }
        boolean matches(MigrationInfo actual) {
            return script.equals(actual.getScript()) && description.equals(actual.getDescription())
                && actual.getType() != null && "SQL".equals(actual.getType().name())
                && Objects.equals(checksum, actual.getChecksum());
        }
    }
    static final Spec SEED = new Spec("13", "V13__seed_character_items.sql", "seed character items", -428379332,
        "df8b52a5c45ca3ffe3906855c0a26f3994ba1a957fed004061cfdb7da29f66d3");
    static final Spec POLICY = new Spec("13.0.1", "V13_0_1__add_mission_policy_and_soft_delete.sql",
        "add mission policy and soft delete", -402479756, "d8f7946228f392a1e3c96f4c6bbf3144491a4bb9830f8d86b78650331629b894");
    static final Spec CONDITION = new Spec("13.1", "V13_1__add_mission_condition_version.sql",
        "add mission condition version", 633094205, "eb16b9da6983f1f1941b1c4efe45497f0d033f25f533f0717aa52e31ca7fd3a5");
    static final Spec ACCOUNT = new Spec("14", "V14__add_account_withdrawal_state.sql",
        "add account withdrawal state", 1170336307, "9ae379847147910db9d714b0d4e96ac5a2f97a6c1c917a4a8d15006ab10b4357");
    static final Spec TIMELINE = new Spec("15", "V15__add_mission_text_timeline.sql",
        "add mission text timeline", 512318458, "02ad836608c6c6c5671bbb7b9ec9152f4291e94bf5e469458eaf1dbc097b4710");
    static final List<Spec> PREDECESSORS = List.of(SEED, POLICY, CONDITION);
    private MissionMigrationContract() { }
}
