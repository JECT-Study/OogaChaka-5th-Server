package com.ject.oogachaka.point.enums;

/**
 * 포인트 증감 사유. DB reason 컬럼(VARCHAR 30)에 문자열로 저장한다.
 */
public enum PointReason {
    /** 미션 보상받기 적립 */
    TASK_REWARD,

    /** 캐릭터 소품 구매 */
    CHARACTER_PURCHASE,

    /** 캐릭터 소품 가챠 뽑기 */
    CHARACTER_GACHA,

    /** 가족 마켓 상품 구매 */
    MARKET_PURCHASE
}
