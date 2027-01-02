ALTER TABLE mission
    ADD COLUMN category VARCHAR(32) NOT NULL DEFAULT 'OTHER',
    ADD COLUMN difficulty VARCHAR(32) NULL,
    ADD COLUMN assigned_parent_id BIGINT NULL,
    ADD COLUMN first_completion_requested_at DATETIME(6) NULL,
    ADD COLUMN deleted_at DATETIME(6) NULL;

-- 수정·삭제 시 과거 인증 유무를 미션 잠금 안에서 확인하는 조회를 지원한다.
CREATE INDEX idx_mission_hist_mission_action ON mission_hist (mission_id, action_type);

-- 기존 금액은 0점·비표준 금액까지 그대로 둔다. 과거 난이도를 추측하지 않는다.
-- 부모가 생성한 미션과 자녀 제안을 승인한 부모만 담당 부모로 복원한다.
UPDATE mission m
JOIN family_member fm ON fm.user_id = m.created_user_id AND fm.family_id = m.family_id
SET m.assigned_parent_id = m.created_user_id
WHERE fm.family_role = 'PARENT';

UPDATE mission m
JOIN (
    SELECT h.mission_id, h.actor_user_id
    FROM mission_hist h
    JOIN (SELECT mission_id, MAX(id) AS id FROM mission_hist
          WHERE action_type = 'REGISTRATION_APPROVED' GROUP BY mission_id) latest ON latest.id = h.id
) approval ON approval.mission_id = m.id
JOIN family_member fm ON fm.user_id = approval.actor_user_id AND fm.family_id = m.family_id
SET m.assigned_parent_id = approval.actor_user_id
WHERE m.assigned_parent_id IS NULL AND fm.family_role = 'PARENT';

UPDATE mission m
JOIN (SELECT mission_id, MIN(created_at) AS first_at FROM mission_hist
      WHERE action_type IN ('COMPLETION_REQUESTED', 'COMPLETION_RETRIED') GROUP BY mission_id) h
ON h.mission_id = m.id
SET m.first_completion_requested_at = h.first_at;
