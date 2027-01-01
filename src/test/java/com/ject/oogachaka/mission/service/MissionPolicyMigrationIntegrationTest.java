package com.ject.oogachaka.mission.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** 격리된 MySQL에 V11까지의 과거 행을 넣은 뒤 소품 13 뒤 미션 13.0.1과 13.1을 연속 적용해 기본 버전 0·금액·담당 부모·인증 이력의 이관 경계를 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class MissionPolicyMigrationIntegrationTest {
    @Container
    private static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    // 기존 0점·비표준 미결 제안은 난이도를 추정하지 않고, 근거 있는 담당 부모와 첫 인증 시각만 복원한다.
    @Test
    void 기존_데이터의_약속_금액과_이력을_보존해_이관한다() throws Exception {
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
            .target("11").load().migrate();
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement()) {
            statement.executeUpdate("""
                INSERT INTO users(id,nickname,point,created_at,updated_at) VALUES
                  (1,'부모',0,NOW(),NOW()),(2,'자녀',0,NOW(),NOW())
                """);
            statement.executeUpdate("INSERT INTO family(id,created_at,updated_at) VALUES (1,NOW(),NOW())");
            statement.executeUpdate("""
                INSERT INTO family_member(family_id,user_id,family_role,created_at,updated_at) VALUES
                  (1,1,'PARENT',NOW(),NOW()),(1,2,'CHILD',NOW(),NOW())
                """);
            statement.executeUpdate("""
                INSERT INTO mission(id,family_id,created_user_id,assigned_child_id,title,start_at,end_at,reward_point,status,created_at,updated_at) VALUES
                  (10,1,1,2,'기존 부모',NOW(),NOW(),37,'TODO',NOW(),NOW()),
                  (11,1,2,2,'미결 영점',NOW(),NOW(),0,'PROPOSED',NOW(),NOW()),
                  (12,1,2,2,'승인 제안',NOW(),NOW(),300,'TODO',NOW(),NOW()),
                  (13,1,1,2,'재도전',NOW(),NOW(),77,'REJECTED',NOW(),NOW())
                """);
            statement.executeUpdate("""
                INSERT INTO mission_hist(mission_id,actor_user_id,action_type,created_at) VALUES
                  (12,1,'REGISTRATION_APPROVED','2026-12-20 09:00:00'),
                  (13,2,'COMPLETION_REQUESTED','2026-12-20 10:00:00'),
                  (13,2,'COMPLETION_RETRIED','2026-12-21 10:00:00')
                """);
        }
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
            .load().migrate();
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT * FROM mission ORDER BY id")) {
            long[] rewards = {37, 0, 300, 77};
            Long[] parents = {1L, null, 1L, 1L};
            int index = 0;
            while (rows.next()) {
                assertThat(rows.getLong("reward_point")).isEqualTo(rewards[index]);
                assertThat(rows.getString("category")).isEqualTo("OTHER");
                assertThat(rows.getString("difficulty")).isNull();
                assertThat(rows.getObject("assigned_parent_id", Long.class)).isEqualTo(parents[index]);
                assertThat(rows.getTimestamp("deleted_at")).isNull();
                assertThat(rows.getLong("condition_version")).isZero();
                if (index == 3) assertThat(rows.getTimestamp("first_completion_requested_at").toLocalDateTime())
                    .isEqualTo(java.time.LocalDateTime.of(2026, 12, 20, 10, 0));
                else assertThat(rows.getTimestamp("first_completion_requested_at")).isNull();
                index++;
            }
            assertThat(index).isEqualTo(4);
            // 이후 구버전 형식으로 새 행을 쓰면 기본 버전은 0이고 담당자 누락은 별도로 복구해야 한다.
            statement.executeUpdate("""
                INSERT INTO mission(id,family_id,created_user_id,assigned_child_id,title,start_at,end_at,reward_point,status,created_at,updated_at)
                VALUES (14,1,1,2,'이관 이후',NOW(),NOW(),100,'TODO',NOW(),NOW())
                """);
            try (var inserted = statement.executeQuery("SELECT condition_version,assigned_parent_id FROM mission WHERE id=14")) {
                assertThat(inserted.next()).isTrue();
                assertThat(inserted.getLong("condition_version")).isZero();
                assertThat(inserted.getObject("assigned_parent_id")).isNull();
            }
        }
    }
}
