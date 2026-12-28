package com.ject.oogachaka.global.image.repository;

import com.ject.oogachaka.global.image.entity.ImageFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 이미지의 실제 연결 대상과 현재 가족 소속을 조합하는 조회. URL 문자열은 권한 근거가 아니다. */
public interface ImageFileRepository extends JpaRepository<ImageFile, String> {

    @Query(value = """
        SELECT COUNT(*) FROM image_file i WHERE i.id = :id AND (
            EXISTS (
                SELECT 1 FROM users u WHERE u.profile_image_id = i.id AND (
                    u.id = :userId OR EXISTS (
                        SELECT 1 FROM family_member viewer
                        JOIN family_member subject ON subject.family_id = viewer.family_id
                        WHERE viewer.user_id = :userId AND subject.user_id = u.id
                    )
                )
            ) OR EXISTS (
                SELECT 1 FROM mission_hist h JOIN mission m ON m.id = h.mission_id
                JOIN family_member viewer ON viewer.family_id = m.family_id
                WHERE h.image_id = i.id AND viewer.user_id = :userId AND m.deleted_at IS NULL
                    AND (viewer.family_role = 'PARENT' OR m.assigned_child_id = :userId)
            )
        )
        """, nativeQuery = true)
    long countReadable(@Param("id") String id, @Param("userId") Long userId);

    // 프로필 교체와 삭제가 같은 트랜잭션에서 실행된다. FK 연결 변경을 먼저 flush한다.
    @Modifying(flushAutomatically = true)
    @Query(value = """
        DELETE FROM image_file WHERE id = :id
            AND NOT EXISTS (SELECT 1 FROM users WHERE profile_image_id = :id)
            AND NOT EXISTS (SELECT 1 FROM mission_hist WHERE image_id = :id)
        """, nativeQuery = true)
    void deleteIfUnlinked(@Param("id") String id);
}
