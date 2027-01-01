package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.support.MissionMySqlDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 각 시험의 새 MySQL 8.4 컨테이너에서 제한 이관 계정·로그 활성·신뢰 설정 0을 사용한다. */
@Testcontainers(disabledWithoutDocker = true)
@Execution(ExecutionMode.SAME_THREAD)
class MissionTimelineMigrationIntegrationTest {

    @Container private final MissionMySqlDatabase mysql = new MissionMySqlDatabase();
    @TempDir Path temporary;

    @BeforeEach
    void 제한된_이관_조건을_확인한다() throws Exception {
        assertThat(query(database(), "SELECT CONCAT(@@log_bin,'|',@@log_bin_trust_function_creators)"))
            .containsExactly("1|0");
        assertThat(query(database(), "SHOW GRANTS"))
            .noneMatch(grant -> grant.contains(" ON *.* ") && !grant.startsWith("GRANT USAGE "));
        assertThat(query(database(), "SELECT CURRENT_ROLE()"))
            .containsExactly("NONE");
    }

    // 빈 DB에 표와 제약만 설치되고 실제 체크섬·빈 표·트리거 부재와 중복 적용 없음이 확인돼야 한다.
    @Test
    void 빈DB_최초이관과_재실행은_성공하고_실제체크섬이_원본과같다() throws Exception {
        String url=database();
        Flyway flyway=config(url).load();
        assertThat(flyway.migrate().migrationsExecuted).isGreaterThan(0);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(query(url,"SELECT checksum FROM flyway_schema_history WHERE version='15'")).containsExactly("512318458");
        assertThat(query(url,"SELECT COUNT(*) FROM mission_timeline_counter")).containsExactly("0");
        assertThat(query(url,"SELECT COUNT(*) FROM mission_timeline_item")).containsExactly("0");
        assertThat(query(url,"SELECT trigger_name FROM information_schema.triggers WHERE trigger_schema=DATABASE()"))
            .isEmpty();
    }

    // 빈 DB 설치 뒤 새 이력·문자를 기록하고 다시 이관해도 항목과 다음 순번이 유지돼야 한다.
    @Test
    void 신규이력과_문자뒤_재실행은_항목과_다음순번을_보존한다() throws Exception {
        String url=database();
        config(url).load().migrate();
        execute(url,"INSERT INTO mission (id,family_id,created_user_id,assigned_child_id,title,status,created_at,updated_at) VALUES (1,1,1,2,'신규 미션','TODO','2026-01-01','2026-01-01')");
        var source=new org.springframework.jdbc.datasource.DriverManagerDataSource(url,mysql.migration().username(),mysql.migration().password());
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);
        var transaction=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        var timeline=new com.ject.oogachaka.mission.repository.MissionTimelineRepository(jdbc);
        transaction.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO mission_hist(id,mission_id,actor_user_id,action_type,message,created_at) VALUES(1,1,2,'COMPLETION_REQUESTED','신규 인증','2026-01-01 01:00:00')");
            var history=com.ject.oogachaka.mission.entity.MissionHistory.create(1L,2L,
                com.ject.oogachaka.mission.enums.MissionActionType.COMPLETION_REQUESTED,"신규 인증",null);
            org.springframework.test.util.ReflectionTestUtils.setField(history,"id",1L);
            timeline.appendHistory(history);
            timeline.insertText(1L,2L,com.ject.oogachaka.family.enums.FamilyRole.CHILD,"new-text","문자");
        });
        var before=query(url,"SELECT CONCAT_WS('|',id,mission_id,sequence_no,kind,sender_user_id,sender_role,COALESCE(history_id,0),COALESCE(text,''),created_at) FROM mission_timeline_item ORDER BY sequence_no");
        assertThat(before).hasSize(2);
        assertThat(config(url).load().migrate().migrationsExecuted).isZero();
        assertThat(query(url,"SELECT CONCAT_WS('|',id,mission_id,sequence_no,kind,sender_user_id,sender_role,COALESCE(history_id,0),COALESCE(text,''),created_at) FROM mission_timeline_item ORDER BY sequence_no")).isEqualTo(before);
        transaction.executeWithoutResult(status -> assertThat(timeline.insertText(1L,2L,
            com.ject.oogachaka.family.enums.FamilyRole.CHILD,"next-text","다음 문자").sequence()).isEqualTo(3));
    }

    // 설치 원본과 다른 SQL로 실행하면 업무 표와 Flyway 이력을 바꾸지 않고 거부해야 한다.
    @Test
    void 원본체크섬불일치는_쓰기없이거절한다() throws Exception {
        String url=database();
        config(url).load().migrate();
        Path changed=temporary.resolve("V15__add_mission_text_timeline.sql");
        try (var resources = Files.list(Path.of("src/main/resources/db/migration"))) {
            for (Path resource : resources.filter(path -> path.toString().endsWith(".sql")).toList()) {
                Files.copy(resource, temporary.resolve(resource.getFileName()));
            }
        }
        Files.writeString(changed,"\n-- 원본과 다른 격리 검증 사본\n",java.nio.file.StandardOpenOption.APPEND);
        var before=query(url,"SELECT CONCAT_WS('|',version,checksum,success) FROM flyway_schema_history ORDER BY installed_rank");
        assertThatThrownBy(()->config(url).locations("filesystem:"+temporary).load().migrate())
            .isInstanceOf(FlywayException.class).hasMessageContaining("checksum mismatch");
        assertThat(query(url,"SELECT CONCAT_WS('|',version,checksum,success) FROM flyway_schema_history ORDER BY installed_rank")).isEqualTo(before);
    }

    // 새 후속 이력이 실제 적용됐으면 알려지지 않은 버전을 무시하고 시작하지 않아야 한다.
    @Test
    void 알수없는후속이력을_미래버전이라고_무시하지않는다() throws Exception {
        String url=database();
        config(url).load().migrate();
        Files.writeString(temporary.resolve("V16__unknown.sql"),"CREATE TABLE unknown_timeline_version (id BIGINT PRIMARY KEY);");
        config(url).locations("classpath:db/migration","filesystem:"+temporary).load().migrate();
        var before=query(url,"SELECT CONCAT_WS('|',version,checksum,success) FROM flyway_schema_history ORDER BY installed_rank");
        assertThatThrownBy(()->config(url).load().migrate()).isInstanceOf(FlywayException.class);
        assertThat(query(url,"SELECT CONCAT_WS('|',version,checksum,success) FROM flyway_schema_history ORDER BY installed_rank")).isEqualTo(before);
    }

    // 첫 설치 중 일부 객체만 생겼다면 덮어쓰지 않고 실패 이력을 남겨야 한다.
    @Test
    void 성공이력없는_부분객체를_덮어쓰지않고_실패한다() throws Exception {
        String url=database();
        config(url).target("12").load().migrate();
        execute(url,"CREATE TABLE mission_timeline_counter (mission_id BIGINT PRIMARY KEY,last_sequence BIGINT NOT NULL)");
        assertThatThrownBy(()->config(url).load().migrate()).isInstanceOf(FlywayException.class);
        assertThat(query(url,"SELECT COUNT(*) FROM mission_timeline_counter")).containsExactly("0");
        assertThat(query(url,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='mission_timeline_item'")).containsExactly("0");
        assertThat(query(url,"SELECT COUNT(*) FROM flyway_schema_history WHERE version='15' AND success=0")).containsExactly("1");
    }

    private FluentConfiguration config(String url) {
        return Flyway.configure().dataSource(url,mysql.migration().username(),mysql.migration().password())
            .locations("classpath:db/migration").ignoreMigrationPatterns("*:pending").validateOnMigrate(true);
    }
    private String database() {
        return mysql.getJdbcUrl();
    }
    private void execute(String url,String sql) throws Exception {
        try(var connection=DriverManager.getConnection(url,mysql.migration().username(),mysql.migration().password());var statement=connection.createStatement()) { statement.execute(sql); }
    }
    private List<String> query(String url,String sql) throws Exception {
        try(var connection=DriverManager.getConnection(url,mysql.migration().username(),mysql.migration().password());var statement=connection.createStatement();var rows=statement.executeQuery(sql)) {
            List<String> result=new ArrayList<>();
            while(rows.next()) result.add(rows.getString(1));
            return result;
        }
    }
}
