package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.CharacterEquipment;
import com.ject.oogachaka.character.enums.EquipSlot;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface CharacterEquipmentRepository extends JpaRepository<CharacterEquipment, Long> {

    List<CharacterEquipment> findByCharacterId(Long characterId);

    /** 사용자 행을 잠근 뒤 호출한다. 빈 슬롯에 동시에 꽂는 요청이 먼저 커밋된 행을 보게 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CharacterEquipment> findByCharacterIdAndEquipSlot(Long characterId, EquipSlot equipSlot);

    void deleteByCharacterIdAndEquipSlot(Long characterId, EquipSlot equipSlot);
}
