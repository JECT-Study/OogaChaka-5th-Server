-- 포인트 이력 조회(사용자·최신순). 유일성 제약은 아니다.
CREATE INDEX `idx_point_hist_user_created` ON point_hist (`user_id`, `created_at`, `id`);

-- 구매 재시도가 포인트를 두 번 차감하지 않도록 사용자·범위·키를 한 건으로 고정한다.
-- MVP에서 유일성 제약은 두지 않는 것이 원칙이나, 멱등 키는 중복 차감을 막으려면 필요하다.
CREATE TABLE idempotency_record (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '멱등 기록 ID',
    `user_id` BIGINT NOT NULL COMMENT '사용자 ID',
    `scope` VARCHAR(64) NOT NULL COMMENT '요청 범위',
    `idempotency_key` VARCHAR(64) NOT NULL COMMENT '멱등 키',
    `request_hash` VARCHAR(64) NOT NULL COMMENT '요청 지문 SHA-256',
    `response_body` TEXT NOT NULL COMMENT '최초 성공 응답 JSON',
    `created_at` DATETIME(6) NOT NULL COMMENT '생성 일시',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_idempotency_user_scope_key` (`user_id`, `scope`, `idempotency_key`)
) COMMENT='요청 멱등 기록';
