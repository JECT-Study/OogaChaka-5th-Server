-- 같은 DB의 V13 미적용을 확인하고 쓰기·스케줄·구버전 복귀를 차단한 연속 첫 전환에만 적용한다.
-- 이미 존재하는 조건 버전이나 양수를 초기화하는 복구 SQL이 아니다.
ALTER TABLE mission ADD COLUMN condition_version BIGINT NOT NULL DEFAULT 0;
