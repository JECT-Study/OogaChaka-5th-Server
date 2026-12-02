package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.CharacterInventory;
import com.ject.oogachaka.character.enums.EquipSlot;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CharacterInventoryRepository extends JpaRepository<CharacterInventory, Long> {

    boolean existsByUserIdAndCharacterItemId(Long userId, Long characterItemId);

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
