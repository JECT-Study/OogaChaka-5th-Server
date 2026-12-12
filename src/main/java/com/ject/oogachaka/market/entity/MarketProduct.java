package com.ject.oogachaka.market.entity;

import com.ject.oogachaka.global.entity.BaseTimeEntity;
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

/** 부모가 가족에게 등록한 보상 상품. 판매 중지는 행을 지우지 않는다. */
@Getter
@Entity
@Table(name = "market_product")
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MarketProduct extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long familyId;

    @Column(nullable = false)
    private Long createdUserId;

    @Column(nullable = false, length = 64)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(length = 2048)
    private String imageUrl;

    @Column(nullable = false)
    private long price;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(length = 255)
    private String purchaseMessage;

    public static MarketProduct create(Long familyId, Long createdUserId, String name, String description,
                                       long price, String purchaseMessage) {
        return MarketProduct.builder()
            .familyId(familyId)
            .createdUserId(createdUserId)
            .name(name)
            .description(description)
            .price(price)
            .purchaseMessage(purchaseMessage)
            .active(true)
            .build();
    }

    public void rename(String name) {
        this.name = name;
    }

    public void changePrice(long price) {
        this.price = price;
    }

    public void changeDescription(String description) {
        this.description = description;
    }

    public void changePurchaseMessage(String purchaseMessage) {
        this.purchaseMessage = purchaseMessage;
    }

    public void changeActive(boolean active) {
        this.active = active;
    }

    public void assignImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }
}
