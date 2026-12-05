package com.ject.oogachaka.global.response;

import java.util.List;
import org.springframework.data.domain.Page;

/** 목록 API의 공통 페이지 본문. */
public record PageResponse<T>(List<T> items, int page, int size, long totalElements) {

    public static <T> PageResponse<T> of(List<T> items, Page<?> page) {
        return new PageResponse<>(items, page.getNumber(), page.getSize(), page.getTotalElements());
    }
}
