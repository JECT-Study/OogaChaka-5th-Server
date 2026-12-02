package com.ject.oogachaka.point.enums;

/**
 * 포인트 이력이 참조하는 관련 데이터의 유형
 */
public enum PointReferenceType {
    /** 마켓 주문 */
    MARKET_ORDER,

    /** 캐릭터 아이템. 소품 구매 이력은 생성된 인벤토리 ID를 가리킨다. */
    CHARACTER_ITEM,

    /** 미션. 보상받기 적립은 미션 ID를 가리킨다. */
    MISSION
}
