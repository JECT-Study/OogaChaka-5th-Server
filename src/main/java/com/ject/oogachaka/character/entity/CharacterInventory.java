package com.ject.oogachaka.character.entity;

import com.ject.oogachaka.global.entity.BaseCreatedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 자녀가 보유한 소품 한 개. 같은 소품은 서비스에서 한 번만 지급한다. */
@Getter
@Entity
@Table(name = "character_inventory")
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CharacterInventory extends BaseCreatedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long characterItemId;

    public static CharacterInventory create(Long userId, Long characterItemId) {
        return CharacterInventory.builder()
            .userId(userId)
            .characterItemId(characterItemId)
            .build();
    }
}
