package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.CharacterItem;
import com.ject.oogachaka.character.enums.EquipSlot;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CharacterItemRepository extends JpaRepository<CharacterItem, Long> {

    Page<CharacterItem> findByActiveTrue(Pageable pageable);

    Page<CharacterItem> findByActiveTrueAndEquipSlot(EquipSlot equipSlot, Pageable pageable);
}
