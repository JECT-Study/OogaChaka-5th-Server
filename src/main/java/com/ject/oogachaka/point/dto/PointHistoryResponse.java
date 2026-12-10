package com.ject.oogachaka.point.dto;

import java.util.List;

public record PointHistoryResponse(
    long balance,
    List<PointHistoryItemResponse> items,
    int page,
    int size,
    long totalElements
) {
}
