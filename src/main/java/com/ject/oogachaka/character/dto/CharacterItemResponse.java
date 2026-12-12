package com.ject.oogachaka.character.dto;

import com.ject.oogachaka.character.entity.CharacterItem;

public record CharacterItemResponse(
    Long itemId,
    String name,
    String description,
    String imageUrl,
    long price,
    String equipSlot,
    boolean isActive,
    boolean isOwned
) {
    public static CharacterItemResponse of(CharacterItem item, boolean owned) {
        return new CharacterItemResponse(
            item.getId(),
            item.getName(),
            item.getDescription(),
            item.getImageUrl(),
            item.getPrice(),
            item.getEquipSlot().name(),
            item.isActive(),
            owned
        );
    }
}
