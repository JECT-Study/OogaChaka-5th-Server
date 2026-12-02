package com.ject.oogachaka.point.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.point.dto.PointBalanceResponse;
import com.ject.oogachaka.point.dto.PointHistoryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/** PointController의 Swagger 문서. */
@Tag(name = "포인트", description = "자녀 포인트 잔액과 적립·사용 이력")
public interface PointControllerDocs {

    @Operation(summary = "내 포인트 잔액",
        description = "로그인한 자녀의 현재 잔액을 반환한다. 홈과 마켓 배지용이다. "
            + "이력이 없어도 잔액은 반환한다. 자녀가 아니면 403 FORBIDDEN, 가족이 없으면 404 FAMILY_NOT_FOUND를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<PointBalanceResponse> getBalance(@Parameter(hidden = true) Long userId);

    @Operation(summary = "내 포인트 이력",
        description = "자녀 본인의 적립·사용 이력과 현재 잔액을 최신순으로 반환한다. "
            + "type은 ALL, EARN, SPEND이며 기본은 ALL이다. from 이상 to 미만이고 둘 다 있으면 from이 to보다 앞서야 한다. "
            + "balance는 필터와 무관한 현재 잔액이다. referenceType은 TASK, CHARACTER, MARKET이다. "
            + "조건이 잘못되면 400 INVALID_QUERY_PARAMETER를 반환한다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<PointHistoryResponse> getHistory(@Parameter(hidden = true) Long userId, Integer page, Integer size,
                                                  String type, String from, String to);
}
