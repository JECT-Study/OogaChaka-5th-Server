package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.CharacterItem;
import com.ject.oogachaka.character.enums.EquipSlot;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CharacterItemRepository extends JpaRepository<CharacterItem, Long> {

    Page<CharacterItem> findByActiveTrue(Pageable pageable);

    Page<CharacterItem> findByActiveTrueAndEquipSlot(EquipSlot equipSlot, Pageable pageable);

    /** 가챠 후보. 같은 난수가 같은 소품을 고르도록 ID 순으로 고정한다. */
    List<CharacterItem> findByActiveTrueOrderByIdAsc();
}
