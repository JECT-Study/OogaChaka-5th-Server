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
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 시스템 소품 카탈로그. 이 API는 조회·구매만 하고 소품 등록은 하지 않는다. */
@Getter
@Entity
@Table(name = "character_item")
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CharacterItem extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(length = 2048)
    private String imageUrl;

    @Column(nullable = false)
    private long price;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private EquipSlot equipSlot;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    public static CharacterItem create(String name, String description, String imageUrl, long price, EquipSlot equipSlot) {
        return CharacterItem.builder()
            .name(name)
            .description(description)
            .imageUrl(imageUrl)
            .price(price)
            .equipSlot(equipSlot)
            .active(true)
            .build();
    }
}
