package com.ject.oogachaka.character.dto;

import com.ject.oogachaka.character.entity.Character;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

public record CharacterCreateResponse(
    Long characterId,
    String name,
    String growthStage,
    int exp,
    OffsetDateTime hatchedAt,
    OffsetDateTime createdAt
) {
    public static CharacterCreateResponse from(Character character) {
        return new CharacterCreateResponse(
            character.getId(),
            character.getName(),
            character.getGrowthStage().name(),
            character.getExp(),
            utc(character.getHatchedAt()),
            utc(character.getCreatedAt())
        );
    }

    static OffsetDateTime utc(LocalDateTime time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
