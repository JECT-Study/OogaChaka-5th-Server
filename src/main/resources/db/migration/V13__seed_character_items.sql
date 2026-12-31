-- 초기 캐릭터 소품 5종 시드.
-- 프론트엔드가 소품 이름(공백 제거)으로 번들 이미지를 찾으므로 이름을 바꾸려면 프론트엔드 매핑도 함께 바꿔야 한다.
-- image_url은 업로드한 보호 이미지용이라 NULL로 둔다.
-- 가격 100은 가챠 1회 가격에 맞춘 임시값이며 팀 확정 후 새 마이그레이션으로 조정한다.
-- 같은 이름이 이미 있으면 넣지 않아 수동으로 먼저 넣은 DB에서도 중복되지 않는다.
-- 시각은 세션 시간대와 무관하게 UTC로 저장한다.
INSERT INTO character_item (`name`, `description`, `image_url`, `price`, `equip_slot`, `is_active`, `created_at`, `updated_at`)
SELECT '산타모자', '포근한 겨울 느낌을 더해 주는 빨간 모자예요.', NULL, 100, 'HEAD', TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM character_item WHERE `name` = '산타모자');

INSERT INTO character_item (`name`, `description`, `image_url`, `price`, `equip_slot`, `is_active`, `created_at`, `updated_at`)
SELECT '유치원 모자', '노란색 동그란 모자로 귀여움이 두 배가 돼요.', NULL, 100, 'HEAD', TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM character_item WHERE `name` = '유치원 모자');

INSERT INTO character_item (`name`, `description`, `image_url`, `price`, `equip_slot`, `is_active`, `created_at`, `updated_at`)
SELECT '파티 모자', '알록달록 땡땡이 무늬로 기분이 좋아지는 모자예요.', NULL, 100, 'HEAD', TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM character_item WHERE `name` = '파티 모자');

INSERT INTO character_item (`name`, `description`, `image_url`, `price`, `equip_slot`, `is_active`, `created_at`, `updated_at`)
SELECT '선글라스', '햇빛이 쨍쨍한 날 멋을 내기 좋아요.', NULL, 100, 'ACCESSORY', TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM character_item WHERE `name` = '선글라스');

INSERT INTO character_item (`name`, `description`, `image_url`, `price`, `equip_slot`, `is_active`, `created_at`, `updated_at`)
SELECT '꽃 왕관', '봄꽃으로 엮은 향기로운 왕관이에요.', NULL, 100, 'HEAD', TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM character_item WHERE `name` = '꽃 왕관');
