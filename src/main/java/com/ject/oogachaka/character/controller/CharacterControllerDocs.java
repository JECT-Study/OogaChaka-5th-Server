package com.ject.oogachaka.character.controller;

import com.ject.oogachaka.character.dto.CharacterCreateResponse;
import com.ject.oogachaka.character.dto.CharacterDetailResponse;
import com.ject.oogachaka.character.dto.CharacterItemResponse;
import com.ject.oogachaka.character.dto.CharacterNameRequest;
import com.ject.oogachaka.character.dto.CharacterNameResponse;
import com.ject.oogachaka.character.dto.CharacterPurchaseRequest;
import com.ject.oogachaka.character.dto.CharacterPurchaseResponse;
import com.ject.oogachaka.character.dto.EquipmentResponse;
import com.ject.oogachaka.character.dto.EquipmentUpdateRequest;
import com.ject.oogachaka.character.dto.InventoryItemResponse;
import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;

/** CharacterController의 Swagger 문서. */
@Tag(name = "캐릭터", description = "자녀 캐릭터, 소품 구매·인벤토리·장착")
public interface CharacterControllerDocs {

    @Operation(summary = "알 생성",
        description = "자녀의 캐릭터를 최초 1회 EGG·경험치 0으로 만든다. 이름이 1~30자가 아니면 400 INVALID_CHARACTER_NAME, "
            + "이미 있으면 409 CHARACTER_ALREADY_EXISTS를 반환한다. Location은 /api/v1/characters/me다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ResponseEntity<ApiResponse<CharacterCreateResponse>> create(@Parameter(hidden = true) Long userId,
                                                                 CharacterNameRequest request);

    @Operation(summary = "내 캐릭터 조회",
        description = "이름, 4단계 성장 상태, 진행률, 장착 소품을 반환한다. 없으면 404 CHARACTER_NOT_FOUND다. "
            + "조회만으로 경험치를 주지 않는다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<CharacterDetailResponse> getMine(@Parameter(hidden = true) Long userId);

    @Operation(summary = "캐릭터 이름 변경",
        description = "본인 캐릭터 이름만 바꾼다. 같은 이름도 성공한다. 경험치와 장착은 바꾸지 않는다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<CharacterNameResponse> rename(@Parameter(hidden = true) Long userId, CharacterNameRequest request);

    @Operation(summary = "보유 소품 목록",
        description = "판매 중지된 소품도 보유 중이면 포함한다. 최신 획득순이다. 슬롯은 HEAD, BODY, ACCESSORY다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<PageResponse<InventoryItemResponse>> listInventory(@Parameter(hidden = true) Long userId,
                                                                    Integer page, Integer size, String equipSlot);

    @Operation(summary = "소품 장착·해제",
        description = "inventoryId로 장착하고 null이면 슬롯을 비운다. 해제는 204이며 이미 비어 있어도 204다. "
            + "판매 중지된 소품도 보유자면 장착할 수 있다. 다른 사용자 소품은 403 FORBIDDEN이다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ResponseEntity<ApiResponse<EquipmentResponse>> updateEquipment(@Parameter(hidden = true) Long userId,
                                                                    String equipSlot, EquipmentUpdateRequest body);

    @Operation(summary = "소품 카탈로그",
        description = "판매 중인 시스템 소품만 반환하고 isOwned로 보유 여부를 표시한다. 캐릭터가 없으면 404다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ApiResponse<PageResponse<CharacterItemResponse>> listItems(@Parameter(hidden = true) Long userId,
                                                                Integer page, Integer size, String equipSlot);

    @Operation(summary = "소품 구매",
        description = "포인트를 즉시 차감하고 인벤토리에 한 번만 넣는다. Idempotency-Key는 UUID다. "
            + "자동 장착과 경험치 변경은 하지 않는다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    ResponseEntity<ApiResponse<CharacterPurchaseResponse>> purchase(@Parameter(hidden = true) Long userId, Long id,
                                                                     String idempotencyKey, CharacterPurchaseRequest request);
}
