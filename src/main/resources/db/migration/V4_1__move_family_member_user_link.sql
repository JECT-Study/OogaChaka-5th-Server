-- 빈 DB 기준: 가족 소속은 구성원이 사용자 ID를 직접 소유한다.
-- 구성원은 이미 생성된 User를 참조하며 한 사용자는 한 가족에 속한다.
ALTER TABLE users
    DROP INDEX `uk_user_family_member`,
    DROP COLUMN `family_member_id`;

ALTER TABLE family_member
    ADD COLUMN `user_id` BIGINT NOT NULL COMMENT '사용자 ID' AFTER `family_id`,
    ADD UNIQUE KEY `uk_family_member_user` (`user_id`),
    ADD KEY `idx_family_member_family_role` (`family_id`, `family_role`),
    ADD CONSTRAINT `fk_family_member_user` FOREIGN KEY (`user_id`) REFERENCES users (`id`),
    ADD CONSTRAINT `fk_family_member_family` FOREIGN KEY (`family_id`) REFERENCES family (`id`);
