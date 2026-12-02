package com.ject.oogachaka.market.entity;

import com.ject.oogachaka.global.entity.BaseTimeEntity;
import com.ject.oogachaka.market.enums.OrderStatus;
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

/** 가족 보상 구매 이력. 상품명·가격·메시지는 구매 시점 값이다. */
@Getter
@Entity
@Table(name = "order_hist")
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OrderHist extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    private Long marketProductId;

    private Long characterItemId;

    @Column(nullable = false, length = 64)
    private String productName;

    @Column(nullable = false)
    private long spentPoints;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Column(length = 255)
    private String purchaseMessage;

    @Column(length = 2048)
    private String productImageUrl;

    private LocalDateTime fulfilledAt;

    private Long fulfilledBy;

    public static OrderHist createMarketOrder(Long userId, Long marketProductId, String productName, long spentPoints,
                                              String purchaseMessage) {
        return OrderHist.builder()
            .userId(userId)
            .marketProductId(marketProductId)
            .productName(productName)
            .spentPoints(spentPoints)
            .purchaseMessage(purchaseMessage)
            .status(OrderStatus.PENDING)
            .build();
    }

    public void assignImageUrl(String productImageUrl) {
        this.productImageUrl = productImageUrl;
    }

    /** 이미 지급된 주문은 최초 시각과 처리자를 유지한다. */
    public void fulfill(Long parentId, LocalDateTime fulfilledAt) {
        if (status == OrderStatus.FULFILLED) {
            return;
        }
        this.status = OrderStatus.FULFILLED;
        this.fulfilledAt = fulfilledAt;
        this.fulfilledBy = parentId;
    }
}
