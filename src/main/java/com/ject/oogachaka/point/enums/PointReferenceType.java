package com.ject.oogachaka.point.enums;

/**
 * 포인트 이력이 가리키는 대상. 응답과 DB에는 이 이름을 그대로 저장한다.
 * TASK는 미션 ID, CHARACTER는 구매·가챠로 생긴 인벤토리 ID, MARKET는 마켓 주문 ID다.
 */
public enum PointReferenceType {
    /** 미션. 보상받기 적립은 미션 ID를 가리킨다. */
    TASK,

    /** 캐릭터 소품. 구매·가챠 이력은 생성된 인벤토리 ID를 가리킨다. */
    CHARACTER,

    /** 마켓 주문. 구매 이력은 주문 ID를 가리킨다. */
    MARKET
}
