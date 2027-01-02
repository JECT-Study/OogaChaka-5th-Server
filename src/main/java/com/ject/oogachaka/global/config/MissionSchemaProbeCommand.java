package com.ject.oogachaka.global.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import org.flywaydb.core.Flyway;
import javax.sql.DataSource;

/** Spring·스케줄러·이관을 기동하지 않고 같은 이미지의 JDBC와 Flyway 검증만 수행한다. */
public final class MissionSchemaProbeCommand {
    static final Set<String> POLICY_COLUMNS = Set.of("category", "difficulty", "assigned_parent_id",
        "first_completion_requested_at", "deleted_at");

    record Applied(int rank, String script, String description, String type, Integer checksum, boolean success) { }
    record Snapshot(boolean mission, boolean otherTables, Set<String> policyColumns, boolean policyIndex,
                    Map<String, Applied> applied, boolean failed, boolean versionColumn,
                    boolean validVersionColumn, boolean invalidValues, boolean checksumsValid) { }
    private record Inspection(String state, String missionTimelineCapability, boolean accountV14,
                              MissionTimelineSchemaInspection.State timeline) { }

    private MissionSchemaProbeCommand() { }

    public static void main(String[] args) {
        try {
            System.out.println("MISSION_SCHEMA_PROBE=" + probe(System.getenv()));
        } catch (Exception failure) {
            // JDBC 예외의 URL·계정·DB 이름을 배포 로그에 출력하지 않는다.
            System.err.println("[deploy] 실제 대상 DB와 정상 이관 상태를 입증하지 못했습니다.");
            System.exit(1);
        }
    }

    static String probe(Map<String, String> env) throws Exception {
        Set<String> connectionOptions = Set.of("SPRING_DATASOURCE_URL", "SPRING_DATASOURCE_USERNAME",
            "SPRING_DATASOURCE_PASSWORD", "SPRING_FLYWAY_URL", "SPRING_FLYWAY_USER", "SPRING_FLYWAY_PASSWORD",
            "SPRING_FLYWAY_ENABLED", "SPRING_FLYWAY_OUT_OF_ORDER");
        for (var entry : env.entrySet()) {
            if ((entry.getKey().startsWith("SPRING_FLYWAY_") || entry.getKey().startsWith("SPRING_DATASOURCE_"))
                && !entry.getValue().isBlank() && !connectionOptions.contains(entry.getKey())) {
                throw new IllegalStateException("별도 프로브에서 지원하지 않는 연결·이관 설정");
            }
        }
        for (String key : Set.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "SPRING_APPLICATION_JSON",
            "_JAVA_OPTIONS", "SPRING_CONFIG_LOCATION", "SPRING_CONFIG_ADDITIONAL_LOCATION")) {
            if (!env.getOrDefault(key, "").isBlank()) throw new IllegalStateException("설정 우선순위 미확인");
        }
        if (!env.getOrDefault("SPRING_FLYWAY_ENABLED", "true").equalsIgnoreCase("true")
            || !env.getOrDefault("SPRING_FLYWAY_OUT_OF_ORDER", "false").equalsIgnoreCase("false")) {
            throw new IllegalStateException("이관 설정 미확인");
        }
        String appUrl = required(env, "SPRING_DATASOURCE_URL");
        String appUser = required(env, "SPRING_DATASOURCE_USERNAME");
        String appPassword = required(env, "SPRING_DATASOURCE_PASSWORD");
        String flywayUrl = env.getOrDefault("SPRING_FLYWAY_URL", appUrl);
        String flywayUser = required(env, "SPRING_FLYWAY_USER");
        String flywayPassword = required(env, "SPRING_FLYWAY_PASSWORD");
        if (!appUrl.startsWith("jdbc:mysql:") || !flywayUrl.startsWith("jdbc:mysql:")) {
            throw new IllegalStateException("지원하지 않는 대상");
        }
        Class.forName("com.mysql.cj.jdbc.Driver");
        DriverManager.setLoginTimeout(10);
        try (Connection app = DriverManager.getConnection(appUrl, appUser, appPassword);
             Connection migration = DriverManager.getConnection(flywayUrl, flywayUser, flywayPassword)) {
            app.setReadOnly(true);
            migration.setReadOnly(true);
            String target = identity(app);
            if (!target.equals(identity(migration))) throw new IllegalStateException("대상 DB 불일치");
            Flyway flyway = configured(flywayUrl, flywayUser, flywayPassword);
            Inspection inspection = inspect(migration, flyway);
            String configuration = digest(String.join("\0", appUrl, appUser, flywayUrl, flywayUser));
            return "{\"state\":\"" + inspection.state() + "\",\"databaseFingerprint\":\"" + digest(target)
                + "\",\"configurationFingerprint\":\"" + configuration
                + "\",\"accountV14\":" + inspection.accountV14()
                + ",\"accountV14Possible\":" + inspection.timeline().accountPossible()
                + ",\"missionTimelineCapability\":" + (inspection.missionTimelineCapability() == null ? "null"
                    : "\"" + inspection.missionTimelineCapability() + "\"")
                + ",\"timelineV15\":" + inspection.timeline().applied()
                + ",\"timelineV15Possible\":" + inspection.timeline().possible()
                + ",\"timelineState\":\"" + inspection.timeline().status()
                + "\",\"timelineAbsenceProven\":" + inspection.timeline().absenceProven() + "}";
        }
    }

    private static Flyway configured(String url, String user, String password) {
        return Flyway.configure().dataSource(url, user, password).load();
    }

    /** 앱 직접 기동과 별도 감사가 동일한 판별을 사용한다. 이 메서드는 migrate를 호출하지 않는다. */
    static String inspect(DataSource app, Flyway flyway) throws Exception {
        try (Connection application = app.getConnection();
             Connection migration = flyway.getConfiguration().getDataSource().getConnection()) {
            application.setReadOnly(true);
            migration.setReadOnly(true);
            if (!identity(application).equals(identity(migration))) throw new IllegalStateException("대상 DB 불일치");
            return inspect(migration, flyway).state();
        }
    }

    private static Inspection inspect(Connection migration, Flyway flyway) throws Exception {
        String target = identity(migration);
        String database = target.substring(target.indexOf('\0') + 1);
        var configuration = flyway.getConfiguration();
        validateTargetSchemas(database, configuration.getDefaultSchema(), configuration.getSchemas(), configuration.getInitSql());
        validateHistoryTable(configuration.getTable());
        String timelineCapability = MissionTimelineCapabilityProbe.inspect(configuration.getClassLoader());
        verifyResources(flyway);
        if (!org.flywaydb.core.api.MigrationVersion.LATEST.equals(flyway.getConfiguration().getTarget())
            || flyway.getConfiguration().isOutOfOrder()) throw new IllegalStateException("연속 이관 설정 필요");
        Snapshot snapshot = snapshot(migration, false, database);
        // pending만 제외하는 읽기 전용 검증 사본이다. 실제 migrate 설정은 변경하지 않는다.
        boolean checksums = readOnlyFlyway(flyway).validateWithResult().validationSuccessful;
        var timeline = MissionTimelineSchemaInspection.inspect(migration, readOnlyFlyway(flyway), snapshot.applied(), timelineCapability);
        Map<String, Applied> predecessors = new HashMap<>(snapshot.applied());
        // 승인된 선택적 이관은 자신의 원본·선행·구조 검사를 모두 통과했을 때만 기존 정책과 분리한다.
        if (timeline.applied()) predecessors.remove("15");
        String state = classify(new Snapshot(snapshot.mission(), snapshot.otherTables(), snapshot.policyColumns(),
            snapshot.policyIndex(), predecessors, snapshot.failed(), snapshot.versionColumn(),
            snapshot.validVersionColumn(), snapshot.invalidValues(), checksums));
        return new Inspection(state, timelineCapability, snapshot.applied().containsKey("14"), timeline);
    }

    /** 연결 DB뿐 아니라 Flyway가 실제 선택하거나 생성할 스키마도 같은 대상이어야 한다. */
    static void validateTargetSchemas(String database, String defaultSchema, String[] schemas, String initSql) {
        if (database == null || database.isBlank() || schemas == null
            || (defaultSchema != null && !database.equals(defaultSchema))
            || (initSql != null && !initSql.isBlank())) {
            throw new IllegalStateException("Flyway 유효 대상 DB를 입증하지 못했습니다.");
        }
        for (String schema : schemas) {
            if (!database.equals(schema)) {
                throw new IllegalStateException("Flyway 유효 대상 DB를 입증하지 못했습니다.");
            }
        }
    }

    static void validateHistoryTable(String table) {
        if (!"flyway_schema_history".equals(table)) {
            throw new IllegalStateException("Flyway 유효 이력 표와 검사 대상이 일치하지 않습니다.");
        }
    }

    private static Flyway readOnlyFlyway(Flyway flyway) {
        return Flyway.configure().configuration(flyway.getConfiguration()).createSchemas(false)
            .initSql("SET SESSION TRANSACTION READ ONLY").skipDefaultCallbacks(true)
            .callbacks(new org.flywaydb.core.api.callback.Callback[0]).ignoreMigrationPatterns("*:pending").load();
    }

    /** 같은 가드를 사용하는 앱끼리 검사와 실제 이관 사이에 끼어들지 못하도록 세션 잠금을 유지한다. */
    static TransitionLock lockTransition(Flyway flyway) {
        Connection connection = null;
        try {
            connection = flyway.getConfiguration().getDataSource().getConnection();
            connection.setReadOnly(true);
            String name = "mission-schema-" + digest(identity(connection)).substring(0, 40);
            try (var statement = connection.prepareStatement("SELECT GET_LOCK(?,10)")) {
                statement.setString(1, name);
                statement.setQueryTimeout(15);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next() || rows.getInt(1) != 1) throw new SQLException("이관 잠금 미확인");
                }
            }
            return new TransitionLock(connection, name);
        } catch (Exception failure) {
            if (connection != null) {
                try { connection.abort(Runnable::run); } catch (SQLException ignored) { }
                try { connection.close(); } catch (SQLException ignored) { }
            }
            throw new IllegalStateException("미션 이관 검사 잠금을 확인하지 못했습니다.");
        }
    }

    static final class TransitionLock implements AutoCloseable {
        private final Connection connection;
        private final String name;

        private TransitionLock(Connection connection, String name) {
            this.connection = connection;
            this.name = name;
        }

        @Override
        public void close() {
            boolean failed = false;
            try (var statement = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                statement.setString(1, name);
                statement.setQueryTimeout(10);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next() || rows.getInt(1) != 1) throw new SQLException("잠금 종료 미확인");
                }
            } catch (SQLException failure) {
                failed = true;
                try { connection.abort(Runnable::run); } catch (SQLException ignored) { }
            } finally {
                try { connection.close(); } catch (SQLException failure) { failed = true; }
            }
            if (failed) throw new IllegalStateException("미션 이관 검사 잠금 종료를 확인하지 못했습니다.");
        }
    }

    private static void verifyResources(Flyway flyway) throws Exception {
        Map<String, String> expected = new HashMap<>();
        for (var spec : MissionMigrationContract.PREDECESSORS) {
            expected.put("db/migration/" + spec.script(), spec.sha256());
        }
        for (var entry : expected.entrySet()) {
            try (var stream = flyway.getConfiguration().getClassLoader().getResourceAsStream(entry.getKey())) {
                if (stream == null || !entry.getValue().equals(HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes())))) {
                    throw new IllegalStateException("승인된 연속 이관 원본 필요");
                }
            }
        }
    }

    private static String required(Map<String, String> env, String key) {
        String value = env.get(key);
        if (value == null || value.isBlank() || value.contains("ENC(") || value.contains("${")) {
            throw new IllegalStateException("명시적 연결 설정 필요");
        }
        return value;
    }

    private static String identity(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (ResultSet rows = statement.executeQuery("SELECT @@server_uuid, DATABASE()")) {
                if (!rows.next() || rows.getString(1) == null || rows.getString(2) == null) {
                    throw new SQLException("대상 식별 불가");
                }
                return rows.getString(1) + "\0" + rows.getString(2);
            }
        }
    }

    private static Snapshot snapshot(Connection connection, boolean checksums, String database) throws SQLException {
        Set<String> tables = new HashSet<>();
        Set<String> columns = new HashSet<>();
        Map<String, Applied> applied = new HashMap<>();
        boolean version = false, validVersion = false, invalid = false, index = false, failed = false;
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (var rows = statement.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()")) {
                while (rows.next()) tables.add(rows.getString(1));
            }
            if (tables.contains("flyway_schema_history")) {
                try (var rows = statement.executeQuery("SELECT installed_rank,version,script,description,type,checksum,success FROM flyway_schema_history")) {
                    while (rows.next()) {
                        if (!rows.getBoolean(7)) failed = true;
                        if (rows.getString(2) == null) continue;
                        String value = rows.getString(2).replace('_', '.');
                        if (applied.put(value, new Applied(rows.getInt(1), rows.getString(3), rows.getString(4), rows.getString(5),
                            rows.getObject(6) == null ? null : rows.getInt(6), rows.getBoolean(7))) != null) failed = true;
                    }
                }
            } else {
                if (!tables.isEmpty()) throw new IllegalStateException("Unversioned schema objects");
                MissionSchemaEmptyInspection.requireEmpty(connection, database);
            }
            if (tables.contains("mission")) {
                try (var rows = statement.executeQuery("SELECT column_name,data_type,is_nullable,column_default,character_maximum_length,datetime_precision FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='mission'")) {
                    while (rows.next()) {
                        if (POLICY_COLUMNS.contains(rows.getString(1))) {
                            String name = rows.getString(1);
                            columns.add(name);
                            boolean shape = switch (name) {
                                case "category" -> "varchar".equalsIgnoreCase(rows.getString(2)) && "NO".equals(rows.getString(3))
                                    && "OTHER".equals(rows.getString(4)) && rows.getInt(5) == 32;
                                case "difficulty" -> "varchar".equalsIgnoreCase(rows.getString(2)) && "YES".equals(rows.getString(3))
                                    && rows.getString(4) == null && rows.getInt(5) == 32;
                                case "assigned_parent_id" -> "bigint".equalsIgnoreCase(rows.getString(2)) && "YES".equals(rows.getString(3));
                                default -> "datetime".equalsIgnoreCase(rows.getString(2)) && "YES".equals(rows.getString(3)) && rows.getInt(6) == 6;
                            };
                            if (!shape) failed = true;
                        }
                        if (rows.getString(1).equals("condition_version")) {
                            version = true;
                            validVersion = rows.getString(2).equalsIgnoreCase("bigint")
                                && rows.getString(3).equals("NO") && "0".equals(rows.getString(4));
                        }
                    }
                }
                try (var rows = statement.executeQuery("SELECT column_name,non_unique FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='mission_hist' AND index_name='idx_mission_hist_mission_action' ORDER BY seq_in_index")) {
                    var indexed = new java.util.ArrayList<String>();
                    while (rows.next()) {
                        indexed.add(rows.getString(1));
                        if (rows.getInt(2) != 1) failed = true;
                    }
                    index = !indexed.isEmpty();
                    if (index && !indexed.equals(java.util.List.of("mission_id", "action_type"))) failed = true;
                }
                if (version) {
                    try (var rows = statement.executeQuery("SELECT COUNT(*) FROM mission WHERE condition_version IS NULL OR condition_version < 0")) {
                        rows.next(); invalid = rows.getLong(1) > 0;
                    }
                }
            }
        }
        boolean otherTables = tables.stream().anyMatch(name -> !name.equals("flyway_schema_history"));
        return new Snapshot(tables.contains("mission"), otherTables, columns, index, applied, failed,
            version, validVersion, invalid, checksums);
    }

    static String classify(Snapshot state) {
        if (state.failed() || !state.checksumsValid()
            || state.applied().values().stream().anyMatch(row -> !row.success() || row.rank() <= 0)) throw new IllegalStateException("이관 기록 미확인");
        for (String version : state.applied().keySet()) {
            if (compare(version, "14") > 0) throw new IllegalStateException("후속 이관 미확인");
        }
        var seed = state.applied().get(MissionMigrationContract.SEED.version());
        var policy = state.applied().get(MissionMigrationContract.POLICY.version());
        var condition = state.applied().get(MissionMigrationContract.CONDITION.version());
        var account = state.applied().get("14");
        // 소품 13 성공은 미션 정책 적용 전이다. 다른 13 이력은 그 자리에 대신 올 수 없다.
        if (seed != null && !MissionMigrationContract.SEED.matches(seed)) throw new IllegalStateException("소품 이관 원본 미확인");
        boolean anyPolicy = !state.policyColumns().isEmpty() || state.policyIndex() || state.versionColumn();
        if (!anyPolicy && policy == null && condition == null && account == null) {
            if (!state.mission() && !state.otherTables() && state.applied().isEmpty()) return "fresh";
            if (state.mission() && !state.applied().isEmpty()
                && state.applied().keySet().stream().allMatch(v -> compare(v, "12") <= 0 || v.equals("13"))) return "pre-v13";
        }
        if (MissionMigrationContract.SEED.matches(seed) && MissionMigrationContract.POLICY.matches(policy)
            && MissionMigrationContract.CONDITION.matches(condition) && state.mission()
            && state.policyColumns().equals(POLICY_COLUMNS) && state.policyIndex() && state.validVersionColumn()
            && !state.invalidValues() && seed.rank() < policy.rank() && policy.rank() < condition.rank()
            && (account == null || (MissionMigrationContract.ACCOUNT.matches(account) && condition.rank() < account.rank()))
            && state.applied().keySet().stream().allMatch(v -> compare(v, "12") <= 0
                || java.util.Set.of("13", "13.0.1", "13.1", "14").contains(v))) return "complete";
        throw new IllegalStateException("부분 이관 또는 독립 선적용");
    }

    private static int compare(String left, String right) {
        String[] a = left.split("\\."), b = right.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int result = Integer.compare(i < a.length ? Integer.parseInt(a[i]) : 0,
                i < b.length ? Integer.parseInt(b[i]) : 0);
            if (result != 0) return result;
        }
        return 0;
    }

    private static String digest(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
