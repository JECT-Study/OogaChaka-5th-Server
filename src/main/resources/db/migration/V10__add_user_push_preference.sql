-- 등록 토큰으로 보내던 종전 동작을 기존·신규 사용자 모두에게 유지한다.
ALTER TABLE users
    ADD COLUMN push_enabled BOOLEAN NOT NULL DEFAULT TRUE COMMENT '계정 전체 푸시 수신 여부';
