package com.ject.oogachaka.character.dto;

import com.ject.oogachaka.character.entity.Character;
import java.time.OffsetDateTime;

public record CharacterNameResponse(Long characterId, String name, OffsetDateTime updatedAt) {
    public static CharacterNameResponse from(Character character) {
        return new CharacterNameResponse(character.getId(), character.getName(), CharacterCreateResponse.utc(character.getUpdatedAt()));
    }
}
