-- 빈 데이터베이스 설치에 필요한 문자·이력 타임라인 표와 제약을 생성한다.
-- 신규 이력과 문자는 애플리케이션의 동일 트랜잭션에서 공통 순번과 연결을 기록한다.
CREATE TABLE mission_timeline_counter (
    mission_id BIGINT NOT NULL,
    last_sequence BIGINT NOT NULL,
    PRIMARY KEY (mission_id),
    CONSTRAINT fk_timeline_counter_mission FOREIGN KEY (mission_id) REFERENCES mission(id),
    CONSTRAINT chk_timeline_counter_sequence CHECK (last_sequence >= 0)
) COMMENT='미션별 대화 순번';

CREATE TABLE mission_timeline_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    mission_id BIGINT NOT NULL,
    sequence_no BIGINT NOT NULL,
    kind VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sender_user_id BIGINT NOT NULL,
    sender_role VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    history_id BIGINT NULL,
    client_message_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    text VARCHAR(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_timeline_mission_sequence (mission_id, sequence_no),
    UNIQUE KEY uk_timeline_history (history_id),
    UNIQUE KEY uk_timeline_client (mission_id, sender_user_id, client_message_id),
    CONSTRAINT fk_timeline_item_mission FOREIGN KEY (mission_id) REFERENCES mission(id),
    CONSTRAINT fk_timeline_item_history FOREIGN KEY (history_id) REFERENCES mission_hist(id),
    CONSTRAINT chk_timeline_item_sequence CHECK (sequence_no > 0),
    CONSTRAINT chk_timeline_item_role CHECK (sender_role IN ('PARENT', 'CHILD')),
    CONSTRAINT chk_timeline_item_kind CHECK (
        (kind = 'HISTORY' AND history_id IS NOT NULL AND client_message_id IS NULL AND text IS NULL)
        OR (kind = 'TEXT' AND history_id IS NULL AND client_message_id IS NOT NULL
            AND CHAR_LENGTH(client_message_id) BETWEEN 1 AND 64
            AND text IS NOT NULL AND CHAR_LENGTH(text) BETWEEN 1 AND 1000)
    )
) COMMENT='문자와 기존 미션 이력을 합친 불변 타임라인';
