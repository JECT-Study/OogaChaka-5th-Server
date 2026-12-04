-- 판매 상태·구매 메시지, 주문 지급 상태와 구매 시점 스냅샷.
-- 상품 1회 구매는 유니크 제약 없이 서비스에서 막는다. 사진 바이너리 복사는 파일 저장소가 담당한다.
ALTER TABLE market_product
    ADD COLUMN `is_active` BOOLEAN NOT NULL DEFAULT TRUE COMMENT '판매 여부' AFTER `price`,
    ADD COLUMN `purchase_message` VARCHAR(255) NULL COMMENT '구매 시 자녀에게 보여줄 메시지' AFTER `is_active`;

ALTER TABLE order_hist
    ADD COLUMN `status` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT '지급 상태' AFTER `spent_points`,
    ADD COLUMN `purchase_message` VARCHAR(255) NULL COMMENT '구매 시점 메시지' AFTER `status`,
    ADD COLUMN `product_image_url` VARCHAR(2048) NULL COMMENT '구매 시점 이미지 경로' AFTER `purchase_message`,
    ADD COLUMN `fulfilled_at` DATETIME(6) NULL COMMENT '지급 완료 일시' AFTER `product_image_url`,
    ADD COLUMN `fulfilled_by` BIGINT NULL COMMENT '지급 처리한 부모 ID' AFTER `fulfilled_at`;

CREATE INDEX `idx_market_product_family_created` ON market_product (`family_id`, `created_at`, `id`);
CREATE INDEX `idx_order_hist_user_created` ON order_hist (`user_id`, `created_at`, `id`);
