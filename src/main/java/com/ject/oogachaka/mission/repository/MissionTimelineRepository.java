package com.ject.oogachaka.mission.repository;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.global.image.ImageUrls;
import com.ject.oogachaka.mission.dto.MissionTimelineItem;
import com.ject.oogachaka.mission.entity.MissionHistory;
import com.ject.oogachaka.mission.enums.MissionActionType;
import com.ject.oogachaka.mission.enums.MissionTimelineKind;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** JPA의 미션 잠금과 같은 데이터소스·트랜잭션에 참여한다. 본문·시각은 DB 저장값으로 응답한다. */
@Repository
@RequiredArgsConstructor
public class MissionTimelineRepository {

    private static final String SELECT_ITEM = """
        SELECT i.*, COALESCE(i.text, h.message) AS body, h.action_type, h.image_url, h.image_id
        FROM mission_timeline_item i LEFT JOIN mission_hist h ON h.id = i.history_id
        """;
    private final JdbcTemplate jdbc;

    public Optional<MissionTimelineItem> findText(Long missionId, Long userId, String clientMessageId) {
        return jdbc.query(SELECT_ITEM + " WHERE i.mission_id = ? AND i.sender_user_id = ? AND i.client_message_id = ?",
            MissionTimelineRepository::map, missionId, userId, clientMessageId).stream().findFirst();
    }

    public MissionTimelineItem insertText(Long missionId, Long userId, FamilyRole role, String key, String text) {
        increment(missionId);
        int inserted = jdbc.update("""
            INSERT INTO mission_timeline_item
                (mission_id, sequence_no, kind, sender_user_id, sender_role, client_message_id, text, created_at)
            SELECT mission_id, last_sequence, 'TEXT', ?, ?, ?, ?, UTC_TIMESTAMP(6)
            FROM mission_timeline_counter WHERE mission_id = ?
            """, userId, role.name(), key, text, missionId);
        requireOne(inserted);
        return findText(missionId, userId, key).orElseThrow();
    }

    /** JPA INSERT 직후 같은 트랜잭션의 저장된 이력 시각·발신자로 연결을 확정한다. */
    public void appendHistory(MissionHistory history) {
        increment(history.getMissionId());
        int inserted = jdbc.update("""
            INSERT INTO mission_timeline_item
                (mission_id, sequence_no, kind, sender_user_id, sender_role, history_id, created_at)
            SELECT h.mission_id, c.last_sequence, 'HISTORY', h.actor_user_id,
                CASE WHEN h.actor_user_id = m.assigned_child_id THEN 'CHILD' ELSE 'PARENT' END,
                h.id, h.created_at
            FROM mission_hist h
            JOIN mission_timeline_counter c ON c.mission_id = h.mission_id
            JOIN mission m ON m.id = h.mission_id
            WHERE h.id = ? AND h.mission_id = ?
            """, history.getId(), history.getMissionId());
        requireOne(inserted);
    }

    private void increment(Long missionId) {
        DataSource source = java.util.Objects.requireNonNull(jdbc.getDataSource());
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.hasResource(source)) {
            throw new IllegalStateException("타임라인 기록은 원래 이력·문자와 같은 데이터소스 트랜잭션에서만 가능합니다.");
        }
        jdbc.update("""
            INSERT INTO mission_timeline_counter (mission_id, last_sequence) VALUES (?, 1)
            ON DUPLICATE KEY UPDATE last_sequence = last_sequence + 1
            """, missionId);
    }

    private static void requireOne(int inserted) {
        if (inserted != 1) {
            throw new IllegalStateException("미션 타임라인 연결을 한 건으로 확정하지 못했습니다.");
        }
    }

    public boolean containsSequence(Long missionId, long sequence) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM mission_timeline_item WHERE mission_id = ? AND sequence_no = ?)
            """, Boolean.class, missionId, sequence));
    }

    public List<MissionTimelineItem> listAfter(Long missionId, long sequence, int limit) {
        return jdbc.query(SELECT_ITEM + " WHERE i.mission_id = ? AND i.sequence_no > ? ORDER BY i.sequence_no LIMIT ?",
            MissionTimelineRepository::map, missionId, sequence, limit);
    }

    private static MissionTimelineItem map(ResultSet row, int index) throws SQLException {
        String action = row.getString("action_type");
        String imageId = row.getString("image_id");
        return new MissionTimelineItem(row.getLong("id"), row.getLong("mission_id"), row.getLong("sequence_no"),
            MissionTimelineKind.valueOf(row.getString("kind")), row.getLong("sender_user_id"),
            FamilyRole.valueOf(row.getString("sender_role")), row.getObject("created_at", LocalDateTime.class).atOffset(ZoneOffset.UTC),
            row.getString("body"), row.getString("client_message_id"), row.getObject("history_id", Long.class),
            action == null ? null : MissionActionType.valueOf(action),
            imageId == null ? row.getString("image_url") : ImageUrls.fromId(imageId), null);
    }
}
