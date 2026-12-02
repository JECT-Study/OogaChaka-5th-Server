package com.ject.oogachaka.character.controller;

import com.ject.oogachaka.character.dto.CharacterCreateResponse;
import com.ject.oogachaka.character.dto.CharacterDetailResponse;
import com.ject.oogachaka.character.dto.CharacterItemResponse;
import com.ject.oogachaka.character.dto.CharacterNameRequest;
import com.ject.oogachaka.character.dto.CharacterNameResponse;
import com.ject.oogachaka.character.dto.CharacterPurchaseRequest;
import com.ject.oogachaka.character.dto.CharacterPurchaseResponse;
import com.ject.oogachaka.character.dto.EquipmentResponse;
import com.ject.oogachaka.character.dto.InventoryItemResponse;
import com.ject.oogachaka.character.service.CharacterService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.ApiResponse;
import com.ject.oogachaka.global.response.PageResponse;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.global.response.code.SuccessCode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class CharacterController implements CharacterControllerDocs {

    private final CharacterService characterService;

    @PostMapping("/api/v1/characters")
    public ResponseEntity<ApiResponse<CharacterCreateResponse>> create(@AuthenticationPrincipal Long userId,
                                                                        @RequestBody(required = false) CharacterNameRequest request) {
        CharacterCreateResponse created = characterService.create(userId, request == null ? null : request.name());
        return ResponseEntity.created(URI.create("/api/v1/characters/me"))
            .body(ApiResponse.success(SuccessCode.CREATED, created));
    }

    @GetMapping("/api/v1/characters/me")
    public ApiResponse<CharacterDetailResponse> getMine(@AuthenticationPrincipal Long userId) {
        return ApiResponse.success(characterService.getMine(userId));
    }

    @PatchMapping("/api/v1/characters/me")
    public ApiResponse<CharacterNameResponse> rename(@AuthenticationPrincipal Long userId,
                                                      @RequestBody(required = false) CharacterNameRequest request) {
        return ApiResponse.success(characterService.rename(userId, request == null ? null : request.name()));
    }

    @GetMapping("/api/v1/characters/me/inventory")
    public ApiResponse<PageResponse<InventoryItemResponse>> listInventory(@AuthenticationPrincipal Long userId,
                                                                            @RequestParam(required = false) Integer page,
                                                                            @RequestParam(required = false) Integer size,
                                                                            @RequestParam(required = false) String equipSlot) {
        return ApiResponse.success(characterService.listInventory(userId, page, size, equipSlot));
    }

    @PutMapping("/api/v1/characters/me/equipment/{equipSlot}")
    public ResponseEntity<ApiResponse<EquipmentResponse>> updateEquipment(@AuthenticationPrincipal Long userId,
                                                                            @PathVariable String equipSlot,
                                                                            @RequestBody(required = false) Map<String, Object> body) {
        if (body == null || !body.containsKey("inventoryId")) {
            throw new BusinessException(ErrorCode.INVALID_EQUIPMENT_REQUEST);
        }
        Object raw = body.get("inventoryId");
        if (raw == null) {
            characterService.unequip(userId, equipSlot);
            return ResponseEntity.noContent().build();
        }
        if (!(raw instanceof Number number)) {
            throw new BusinessException(ErrorCode.INVALID_EQUIPMENT_REQUEST);
        }
        EquipmentResponse equipped = characterService.equip(userId, equipSlot, exactInventoryId(number));
        return ResponseEntity.ok(ApiResponse.success(equipped));
    }

    /** JSON 숫자의 소수부와 long 범위를 벗어난 값은 다른 인벤토리로 잘라 장착하지 않는다. */
    private static long exactInventoryId(Number number) {
        long value;
        if (number instanceof Double || number instanceof Float) {
            double raw = number.doubleValue();
            if (!Double.isFinite(raw) || raw != Math.rint(raw) || raw < 1d || raw > Long.MAX_VALUE) {
                throw new BusinessException(ErrorCode.INVALID_EQUIPMENT_REQUEST);
            }
            value = (long) raw;
        } else if (number instanceof BigDecimal decimal) {
            value = exactLong(decimal);
        } else if (number instanceof BigInteger integer) {
            value = exactLong(integer);
        } else {
            value = number.longValue();
        }
        if (value <= 0) {
            throw new BusinessException(ErrorCode.INVALID_EQUIPMENT_REQUEST);
        }
        return value;
    }

    private static long exactLong(BigDecimal value) {
        try {
            return value.longValueExact();
        } catch (ArithmeticException exception) {
            throw new BusinessException(ErrorCode.INVALID_EQUIPMENT_REQUEST);
        }
    }

    private static long exactLong(BigInteger value) {
        try {
            return value.longValueExact();
        } catch (ArithmeticException exception) {
            throw new BusinessException(ErrorCode.INVALID_EQUIPMENT_REQUEST);
        }
    }

    @GetMapping("/api/v1/character-items")
    public ApiResponse<PageResponse<CharacterItemResponse>> listItems(@AuthenticationPrincipal Long userId,
                                                                       @RequestParam(required = false) Integer page,
                                                                       @RequestParam(required = false) Integer size,
                                                                       @RequestParam(required = false) String equipSlot) {
        return ApiResponse.success(characterService.listItems(userId, page, size, equipSlot));
    }

    @PostMapping("/api/v1/character-items/{id}/purchases")
    public ResponseEntity<ApiResponse<CharacterPurchaseResponse>> purchase(@AuthenticationPrincipal Long userId,
                                                                             @PathVariable Long id,
                                                                             @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                                             @RequestBody(required = false) CharacterPurchaseRequest request) {
        Long expectedPrice = request == null ? null : request.expectedPrice();
        CharacterPurchaseResponse purchased = characterService.purchase(userId, id, expectedPrice, idempotencyKey);
        return ResponseEntity.status(SuccessCode.CREATED.getHttpStatus())
            .body(ApiResponse.success(SuccessCode.CREATED, purchased));
    }
}
