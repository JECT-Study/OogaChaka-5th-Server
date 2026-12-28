-- 기존 계정·가족·로그인 연결을 삭제하지 않고 이용 자격만 종료한다.
ALTER TABLE users ADD COLUMN deactivated_at DATETIME(6) NULL COMMENT '이용 중지 일시';
ALTER TABLE family ADD COLUMN closed_at DATETIME(6) NULL COMMENT '마지막 보호자 탈퇴에 따른 이용 중지 일시';

-- 종료된 소셜 연결은 기록으로 보존하고 동일 제공자의 재가입은 새 사용자로 허용한다.
-- NULL인 생성 키는 UNIQUE 중복 검사 대상이 아니며 살아 있는 연결은 하나만 허용한다.
ALTER TABLE social_account
    ADD COLUMN retired_at DATETIME(6) NULL COMMENT '로그인 연결 종료 일시',
    ADD COLUMN active_provider_user_id_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin
        GENERATED ALWAYS AS (CASE WHEN retired_at IS NULL THEN provider_user_id_hash ELSE NULL END) STORED,
    DROP INDEX uk_social_account_provider_user,
    ADD UNIQUE KEY uk_social_account_provider_user (auth_provider, active_provider_user_id_hash);
