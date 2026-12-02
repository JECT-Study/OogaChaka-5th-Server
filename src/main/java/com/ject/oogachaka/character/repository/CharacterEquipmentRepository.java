package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.CharacterEquipment;
import com.ject.oogachaka.character.enums.EquipSlot;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CharacterEquipmentRepository extends JpaRepository<CharacterEquipment, Long> {

    List<CharacterEquipment> findByCharacterId(Long characterId);

    Optional<CharacterEquipment> findByCharacterIdAndEquipSlot(Long characterId, EquipSlot equipSlot);

    void deleteByCharacterIdAndEquipSlot(Long characterId, EquipSlot equipSlot);
}
