package com.ject.oogachaka.character.dto;

import com.ject.oogachaka.character.entity.CharacterInventory;
import com.ject.oogachaka.character.entity.CharacterItem;
import java.time.OffsetDateTime;

public record InventoryItemResponse(
    Long inventoryId,
    Long itemId,
    String name,
    String description,
    String imageUrl,
    long price,
    String equipSlot,
    boolean isActive,
    boolean isEquipped,
    OffsetDateTime acquiredAt
) {
    public static InventoryItemResponse of(CharacterInventory inventory, CharacterItem item, boolean equipped) {
        return new InventoryItemResponse(
            inventory.getId(),
            item.getId(),
            item.getName(),
            item.getDescription(),
            item.getImageUrl(),
            item.getPrice(),
            item.getEquipSlot().name(),
            item.isActive(),
            equipped,
            CharacterCreateResponse.utc(inventory.getCreatedAt())
        );
    }
}
