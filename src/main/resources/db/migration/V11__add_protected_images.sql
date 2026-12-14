-- 원본 파일명·경로는 신뢰하거나 저장하지 않는다. 도메인 목록은 ID/URL만 조회한다.
CREATE TABLE image_file (
    id VARCHAR(36) NOT NULL,
    owner_user_id BIGINT NOT NULL,
    content_type VARCHAR(32) NOT NULL,
    byte_size INT NOT NULL,
    width INT NOT NULL,
    height INT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_image_file_owner FOREIGN KEY (owner_user_id) REFERENCES users(id),
    CONSTRAINT chk_image_file_type CHECK (content_type IN ('image/png', 'image/jpeg')),
    CONSTRAINT chk_image_file_size CHECK (byte_size BETWEEN 1 AND 5242880),
    CONSTRAINT chk_image_file_dimensions CHECK (width BETWEEN 1 AND 4096 AND height BETWEEN 1 AND 4096)
);

CREATE TABLE image_content (
    id VARCHAR(36) NOT NULL,
    content MEDIUMBLOB NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_image_content_file FOREIGN KEY (id) REFERENCES image_file(id) ON DELETE CASCADE,
    CONSTRAINT chk_image_content_size CHECK (OCTET_LENGTH(content) BETWEEN 1 AND 5242880)
);

ALTER TABLE users
    ADD COLUMN profile_image_id VARCHAR(36) NULL,
    ADD UNIQUE KEY uk_user_profile_image (profile_image_id),
    ADD CONSTRAINT chk_user_image_source CHECK (profile_image_id IS NULL OR profile_image_url IS NULL),
    ADD CONSTRAINT fk_user_profile_image FOREIGN KEY (profile_image_id) REFERENCES image_file(id);

ALTER TABLE mission_hist
    ADD COLUMN image_id VARCHAR(36) NULL,
    ADD UNIQUE KEY uk_mission_hist_image (image_id),
    ADD CONSTRAINT chk_mission_hist_image_source CHECK (image_id IS NULL OR image_url IS NULL),
    ADD CONSTRAINT fk_mission_hist_image FOREIGN KEY (image_id) REFERENCES image_file(id);
