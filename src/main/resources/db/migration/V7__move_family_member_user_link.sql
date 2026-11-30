-- 빈 DB 기준: 가족 소속은 구성원이 사용자 ID를 직접 소유한다.
-- 자녀도 가족 생성 시 User가 먼저 만들어지므로 user_id는 필수다.
ALTER TABLE users
    DROP INDEX `uk_user_family_member`,
    DROP COLUMN `family_member_id`;

ALTER TABLE family_member
    ADD COLUMN `user_id` BIGINT NOT NULL COMMENT '사용자 ID' AFTER `family_id`,
    ADD UNIQUE KEY `uk_family_member_user` (`user_id`),
    ADD KEY `idx_family_member_family_role` (`family_id`, `family_role`),
    ADD CONSTRAINT `fk_family_member_user` FOREIGN KEY (`user_id`) REFERENCES users (`id`),
    ADD CONSTRAINT `fk_family_member_family` FOREIGN KEY (`family_id`) REFERENCES family (`id`);
