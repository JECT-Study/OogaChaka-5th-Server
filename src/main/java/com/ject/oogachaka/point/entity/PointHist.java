package com.ject.oogachaka.point.entity;

import com.ject.oogachaka.global.entity.BaseCreatedEntity;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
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

/** 포인트 증감 이력. 잔액 변경과 같은 트랜잭션에서만 만든다. */
@Getter
@Entity
@Table(name = "point_hist")
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PointHist extends BaseCreatedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    /** 적립은 양수, 사용은 음수다. */
    @Column(nullable = false)
    private long amount;

    /**
     * 저장된 사유 문자열 그대로다. 쓰기는 항상 PointReason 이름을 넣는다.
     * enum으로 매핑하지 않아 이 버전이 모르는 사유(이후 버전이 남긴 행)가 있어도 이력 조회가 실패하지 않는다.
     */
    @Column(name = "reason", length = 30)
    private String reasonCode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 32)
    private PointReferenceType pointReferenceType;

    @Column
    private Long pointReferenceId;

    @Column(nullable = false)
    private long afterPoint;

    public static PointHist create(Long userId, long amount, PointReason reason,
                                    PointReferenceType pointReferenceType, Long pointReferenceId, long afterPoint) {
        return PointHist.builder()
            .userId(userId)
            .amount(amount)
            .reasonCode(reason == null ? null : reason.name())
            .pointReferenceType(pointReferenceType)
            .pointReferenceId(pointReferenceId)
            .afterPoint(afterPoint)
            .build();
    }

    /** 알려진 사유면 enum을, 없거나 이 버전이 모르는 사유면 null을 돌려준다. 원문은 getReasonCode()로 읽는다. */
    public PointReason getReason() {
        if (reasonCode == null) {
            return null;
        }
        for (PointReason candidate : PointReason.values()) {
            if (candidate.name().equals(reasonCode)) {
                return candidate;
            }
        }
        return null;
    }
}
