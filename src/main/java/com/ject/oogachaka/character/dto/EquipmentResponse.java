package com.ject.oogachaka.character.dto;

public record EquipmentResponse(
    String equipSlot,
    Long inventoryId,
    Long itemId,
    String name,
    String imageUrl
) {
}
