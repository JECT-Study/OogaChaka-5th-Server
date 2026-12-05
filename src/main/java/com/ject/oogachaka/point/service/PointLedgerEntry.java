package com.ject.oogachaka.point.service;

import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;

/** earn/spend가 남긴 이력 한 건. 미션 보상 지급과 구매 서비스가 잔액과 참조를 확인하는 데 쓴다. */
public record PointLedgerEntry(
    Long pointHistoryId,
    long amount,
    long balance,
    PointReason reason,
    PointReferenceType referenceType,
    Long referenceId
) {
    public static PointLedgerEntry from(PointHist history) {
        return new PointLedgerEntry(
            history.getId(),
            history.getAmount(),
            history.getAfterPoint(),
            history.getReason(),
            history.getPointReferenceType(),
            history.getPointReferenceId()
        );
    }
}
