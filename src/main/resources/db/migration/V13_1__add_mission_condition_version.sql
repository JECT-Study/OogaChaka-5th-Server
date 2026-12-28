-- 이전 수정 여부를 증명할 이력이 없으므로 기존 행은 모두 최신 조건 확인이 필요한 양수로 시작한다.
ALTER TABLE mission ADD COLUMN condition_version BIGINT NOT NULL DEFAULT 1;

-- 이관 이후 생성되는 행만 미변경 버전 0을 기본으로 사용한다.
ALTER TABLE mission ALTER COLUMN condition_version SET DEFAULT 0;
