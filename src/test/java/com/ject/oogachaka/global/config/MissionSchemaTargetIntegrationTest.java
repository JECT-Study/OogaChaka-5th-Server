package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** 격리된 두 DB의 스키마·이력·업무 데이터를 첫 쓰기 전후로 대조한다. */
@Testcontainers(disabledWithoutDocker = true)
class MissionSchemaTargetIntegrationTest {
    @Container
    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
        .withDatabaseName("db_a").withPassword("fixture-only");

    @BeforeEach
    void 동일한_이관_이전_두_DB를_준비한다() throws Exception {
        try (var connection = DriverManager.getConnection(url("db_a"), "root", MYSQL.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("DROP DATABASE db_a");
            statement.execute("DROP DATABASE IF EXISTS db_b");
            statement.execute("CREATE DATABASE db_a");
            statement.execute("CREATE DATABASE db_b");
        }
        for (String database : List.of("db_a", "db_b")) {
            Flyway.configure().dataSource(url(database), "root", MYSQL.getPassword()).target("11").load().migrate();
            try (var connection = DriverManager.getConnection(url(database), "root", MYSQL.getPassword());
                 var statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO users(id,nickname,point,created_at,updated_at) VALUES (1,'검증',37,NOW(),NOW())");
                statement.executeUpdate("INSERT INTO mission(id,family_id,created_user_id,assigned_child_id,title,reward_point,status,created_at,updated_at) VALUES (1,1,1,2,'기존 약속',37,'TODO',NOW(),NOW())");
            }
        }
    }

    // 두 연결의 DATABASE()가 같아도 기본·첫 스키마·추가 스키마가 다르면 어느 DB에도 쓰지 않는다.
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void 실제_이관_대상_불일치는_두_DB를_보존한다(int choice) throws Exception {
        var configuration = Flyway.configure().dataSource(url("db_a"), "root", MYSQL.getPassword());
        if (choice == 0) configuration.defaultSchema("db_b");
        if (choice == 1) configuration.schemas("db_b");
        if (choice == 2) configuration.defaultSchema("db_a").schemas("db_a", "db_b");
        Flyway flyway = configuration.load();
        var app = new DriverManagerDataSource(url("db_a"), "root", MYSQL.getPassword());
        var beforeA = snapshot("db_a");
        var beforeB = snapshot("db_b");
        assertThatThrownBy(() -> MissionSchemaMigrationConfig.migrateAfterInspection(app, flyway))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("기동을 중단");
        assertThat(snapshot("db_a")).isEqualTo(beforeA);
        assertThat(snapshot("db_b")).isEqualTo(beforeB);
    }

    // 연결 자체가 서로 다른 DB인 사례는 같은 연결에서 스키마만 바꾼 대조와 분리한다.
    @Test
    void 서로_다른_실제_연결_DB는_첫_쓰기_전에_차단한다() throws Exception {
        var app = new DriverManagerDataSource(url("db_a"), "root", MYSQL.getPassword());
        Flyway flyway = Flyway.configure().dataSource(url("db_b"), "root", MYSQL.getPassword()).load();
        try (var a = app.getConnection(); var b = flyway.getConfiguration().getDataSource().getConnection();
             var sa = a.createStatement(); var sb = b.createStatement();
             var ra = sa.executeQuery("SELECT DATABASE()"); var rb = sb.executeQuery("SELECT DATABASE()")) {
            assertThat(ra.next()).isTrue();assertThat(rb.next()).isTrue();
            assertThat(ra.getString(1)).isEqualTo("db_a");assertThat(rb.getString(1)).isEqualTo("db_b");
        }
        var beforeA = snapshot("db_a");var beforeB = snapshot("db_b");
        assertThatThrownBy(() -> MissionSchemaProbeCommand.inspect(app, flyway))
            .isInstanceOf(IllegalStateException.class).hasMessage("대상 DB 불일치");
        assertThatThrownBy(() -> MissionSchemaMigrationConfig.migrateAfterInspection(app, flyway))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("기동을 중단");
        assertThat(snapshot("db_a")).isEqualTo(beforeA);assertThat(snapshot("db_b")).isEqualTo(beforeB);
    }

    // 명명 설정 때문에 승인 파일이 실제 이관 목록에서 빠지면 빈 DB도 기동시키지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {"prefix", "suffix"})
    void 실제_대상에서_필수_이관이_제외되면_차단한다(String option) throws Exception {
        try (var connection = DriverManager.getConnection(url("db_b"), "root", MYSQL.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("DROP DATABASE db_a");statement.execute("CREATE DATABASE db_a");
        }
        var configuration = Flyway.configure().dataSource(url("db_a"), "root", MYSQL.getPassword());
        if (option.equals("prefix")) configuration.sqlMigrationPrefix("X");
        else configuration.sqlMigrationSuffixes(".txt");
        var beforeA = snapshot("db_a");var beforeB = snapshot("db_b");
        var app = new DriverManagerDataSource(url("db_a"), "root", MYSQL.getPassword());
        assertThatThrownBy(() -> MissionSchemaMigrationConfig.migrateAfterInspection(app, configuration.load()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("기동을 중단");
        assertThat(snapshot("db_a")).isEqualTo(beforeA);assertThat(snapshot("db_b")).isEqualTo(beforeB);
    }

    // 같은 연결·스키마라도 다른 이력 표를 선택하면 빈 DB의 첫 객체 생성 전에 중단해야 한다.
    @Test
    void 다른_이력_표는_빈_DB의_첫_쓰기_전에_차단한다() throws Exception {
        try (var connection = DriverManager.getConnection(url("db_b"), "root", MYSQL.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("DROP DATABASE db_a");
            statement.execute("CREATE DATABASE db_a");
        }
        var beforeA = snapshot("db_a");
        var beforeB = snapshot("db_b");
        Throwable failure = null;
        try {
            MissionSchemaMigrationConfig.migrateAfterInspection(new DriverManagerDataSource(url("db_a"), "root", MYSQL.getPassword()),
                Flyway.configure().dataSource(url("db_a"), "root", MYSQL.getPassword()).table("alternate_history").load());
        } catch (Throwable observed) {
            failure = observed;
        }
        var afterA = snapshot("db_a");
        var afterB = snapshot("db_b");
        // 격리 픽스처의 메타데이터만 선택적으로 보존하며 접속 정보는 기록하지 않는다.
        String evidence = System.getProperty("mission.schema.evidence");
        if (evidence != null) {
            java.nio.file.Files.writeString(java.nio.file.Path.of(evidence),
                new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of(
                    "beforeA", beforeA, "afterA", afterA, "beforeB", beforeB, "afterB", afterB,
                    "rejected", failure != null)));
        }
        assertThat(failure).isInstanceOf(IllegalStateException.class).hasMessageContaining("기동을 중단");
        assertThat(afterA).isEqualTo(beforeA);
        assertThat(afterB).isEqualTo(beforeB);
    }

    // 기본 대상의 정상 첫 전환은 연결 DB만 이관하고 명시적 동일 대상 재기동도 다른 DB를 건드리지 않는다.
    @Test
    void 정상_기본_경로와_동일_대상은_유지한다() throws Exception {
        var app = new DriverManagerDataSource(url("db_a"), "root", MYSQL.getPassword());
        var beforeB = snapshot("db_b");
        MissionSchemaMigrationConfig.migrateAfterInspection(app,
            Flyway.configure().dataSource(url("db_a"), "root", MYSQL.getPassword()).load());
        var migratedA = snapshot("db_a");
        assertThat(migratedA).anyMatch(row -> row.contains("condition_version"));
        MissionSchemaMigrationConfig.migrateAfterInspection(app, Flyway.configure()
            .dataSource(url("db_a"), "root", MYSQL.getPassword()).defaultSchema("db_a").schemas("db_a")
            .table("flyway_schema_history").load());
        assertThat(snapshot("db_a")).isEqualTo(migratedA);
        assertThat(snapshot("db_b")).isEqualTo(beforeB);
    }

    private String url(String database) {
        return MYSQL.getJdbcUrl().replace("/db_a", "/" + database);
    }

    private List<String> snapshot(String database) throws Exception {
        List<String> result = new ArrayList<>();
        try (var connection = DriverManager.getConnection(url(database), "root", MYSQL.getPassword());
             var statement = connection.createStatement()) {
            List<String> queries = new ArrayList<>(List.of(
                "SELECT table_name,column_name,column_type,is_nullable,column_default FROM information_schema.columns WHERE table_schema=DATABASE() ORDER BY table_name,ordinal_position",
                "SELECT table_name,index_name,seq_in_index,column_name,non_unique FROM information_schema.statistics WHERE table_schema=DATABASE() ORDER BY table_name,index_name,seq_in_index"));
            List<String> tables = new ArrayList<>();
            try (var rows = statement.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()")) {
                while (rows.next()) tables.add(rows.getString(1));
            }
            for (String history : List.of("flyway_schema_history", "alternate_history")) {
                if (tables.contains(history)) queries.add("SELECT installed_rank,version,script,checksum,success FROM " + history + " ORDER BY installed_rank");
            }
            if (tables.contains("users")) queries.add("SELECT id,nickname,point FROM users ORDER BY id");
            if (tables.contains("mission")) queries.add("SELECT id,title,reward_point,status FROM mission ORDER BY id");
            for (String query : queries) {
                try (var rows = statement.executeQuery(query)) {
                    while (rows.next()) {
                        StringBuilder row = new StringBuilder();
                        for (int column = 1; column <= rows.getMetaData().getColumnCount(); column++) {
                            row.append(rows.getString(column)).append('|');
                        }
                        result.add(row.toString());
                    }
                }
            }
        }
        return result;
    }
}
