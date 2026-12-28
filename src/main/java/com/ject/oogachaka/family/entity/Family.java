package com.ject.oogachaka.family.entity;

import com.ject.oogachaka.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 가족
 */
@Getter
@Entity
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Family extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 마지막 보호자 탈퇴 시 기록을 보존한 채 이용을 중지한다. */
    @Column
    private LocalDateTime closedAt;

    public boolean isAvailable() {
        return closedAt == null;
    }

    public void close(LocalDateTime now) {
        if (closedAt == null) {
            closedAt = now;
        }
    }

    public static Family create() {
        return Family.builder().build();
    }
}
