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
}
