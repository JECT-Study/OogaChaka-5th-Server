package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.CharacterInventory;
import com.ject.oogachaka.character.enums.EquipSlot;
import jakarta.persistence.LockModeType;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CharacterInventoryRepository extends JpaRepository<CharacterInventory, Long> {

    /** 사용자 행을 잠근 뒤 호출한다. 잠금 조회라 먼저 커밋된 구매를 스냅샷이 가리지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select inventory from CharacterInventory inventory
        where inventory.userId = :userId and inventory.characterItemId = :characterItemId
        """)
    List<CharacterInventory> findByUserIdAndCharacterItemIdForUpdate(@Param("userId") Long userId,
                                                                     @Param("characterItemId") Long characterItemId);

    /** 사용자 행을 잠근 뒤 호출한다. 잠금 조회라 바깥 트랜잭션이 REPEATABLE READ여도 먼저 커밋된 지급을 스냅샷이 가리지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select inventory from CharacterInventory inventory where inventory.userId = :userId")
    List<CharacterInventory> findByUserIdForUpdate(@Param("userId") Long userId);

    @Query("select inventory.characterItemId from CharacterInventory inventory where inventory.userId = :userId")
    List<Long> findItemIdsByUserId(@Param("userId") Long userId);

    @Query("""
        select inventory from CharacterInventory inventory, CharacterItem item
        where inventory.characterItemId = item.id
          and inventory.userId = :userId
          and item.equipSlot = :equipSlot
        """)
    Page<CharacterInventory> findByUserIdAndEquipSlot(@Param("userId") Long userId, @Param("equipSlot") EquipSlot equipSlot,
                                                      Pageable pageable);

    Page<CharacterInventory> findByUserId(Long userId, Pageable pageable);
}
