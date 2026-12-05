package com.ject.oogachaka.character.entity;

import com.ject.oogachaka.character.enums.EquipSlot;
import com.ject.oogachaka.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 슬롯당 하나. 해제하면 행을 지우고 인벤토리 소유는 남긴다. 기존 유일성 제약은 V1에 있다. */
@Getter
@Entity
@Table(name = "character_equipment", uniqueConstraints = {
    @UniqueConstraint(name = "uk_character_equipment_slot", columnNames = {"character_id", "equip_slot"}),
    @UniqueConstraint(name = "uk_character_equipment_inventory", columnNames = {"character_inventory_id"})
})
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CharacterEquipment extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long characterId;

    @Column(nullable = false)
    private Long characterInventoryId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private EquipSlot equipSlot;

    public static CharacterEquipment create(Long characterId, Long characterInventoryId, EquipSlot equipSlot) {
        return CharacterEquipment.builder()
            .characterId(characterId)
            .characterInventoryId(characterInventoryId)
            .equipSlot(equipSlot)
            .build();
    }

    public void replaceInventory(Long characterInventoryId) {
        this.characterInventoryId = characterInventoryId;
    }
}
