-- 인벤토리 잠금 조회(사용자별, 사용자·소품별)가 다른 자녀 행을 훑지 않도록 하는 비고유 인덱스다.
CREATE INDEX `idx_character_inventory_user_id` ON character_inventory (`user_id`, `id`);
