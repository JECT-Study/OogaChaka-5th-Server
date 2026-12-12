package com.ject.oogachaka.character.entity;

import com.ject.oogachaka.character.enums.GrowthStage;
import com.ject.oogachaka.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 자녀 한 명의 캐릭터. 사용자당 한 마리는 서비스에서 보장한다. */
@Getter
@Entity
@Table(name = "characters")
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Character extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(length = 30)
    private String name;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 32)
    private GrowthStage growthStage;

    @Column(nullable = false)
    private int exp;

    @Column
    private LocalDateTime hatchedAt;

    public static Character create(Long userId, String name) {
        return Character.builder()
            .userId(userId)
            .name(name)
            .growthStage(GrowthStage.EGG)
            .exp(0)
            .build();
    }

    public void rename(String name) {
        this.name = name;
    }

    public void applyGrowth(int exp, GrowthStage growthStage, LocalDateTime hatchedAt) {
        this.exp = exp;
        this.growthStage = growthStage;
        this.hatchedAt = hatchedAt;
    }
}
