-- 캐릭터 잠금 조회(사용자·id 순)가 다른 자녀 행을 훑지 않도록 하는 비고유 인덱스다.
CREATE INDEX `idx_characters_user_id` ON characters (`user_id`, `id`);
