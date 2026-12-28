package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.Character;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CharacterRepository extends JpaRepository<Character, Long> {

    Optional<Character> findFirstByUserIdOrderByIdAsc(Long userId);

    /** 사용자 행을 잠근 뒤 호출한다. 잠금 조회라 트랜잭션 스냅샷보다 먼저 커밋된 캐릭터를 본다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select character from Character character where character.userId = :userId order by character.id asc")
    List<Character> findByUserIdForUpdate(@Param("userId") Long userId);

    /**
     * 초기화 여부만 최신 값으로 확인한다. 사용자 행을 먼저 잠근다.
     * 엔티티를 로드하면 이전에 읽은 캐릭터의 오래된 필드에 잠금 모드만 올라갈 수 있으므로 ID만 읽는다.
     */
    @Query(value = "select id from characters where user_id = :userId order by id asc for update", nativeQuery = true)
    List<Long> findIdsByUserIdForUpdate(@Param("userId") Long userId);
}
