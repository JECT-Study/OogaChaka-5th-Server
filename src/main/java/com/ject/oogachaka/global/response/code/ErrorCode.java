package com.ject.oogachaka.global.response.code;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "올바르지 않은 요청입니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다."),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "요청한 리소스를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "지원하지 않는 HTTP 메서드입니다."),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "NOT_ACCEPTABLE", "지원하지 않는 응답 형식입니다."),
    CONFLICT(HttpStatus.CONFLICT, "CONFLICT", "요청이 현재 리소스 상태와 충돌합니다."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "지원하지 않는 요청 형식입니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR", "서버 내부 오류가 발생했습니다."),
    CRYPTO_OPERATION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "CRYPTO_OPERATION_FAILED", "암호화 처리 중 오류가 발생했습니다."),

    // 도메인 오류 코드는 아래에 도메인별로 추가한다.
    AUTH_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "AUTH_TOKEN_EXPIRED", "인증 토큰이 만료되었습니다."),
    AUTH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "AUTH_TOKEN_INVALID", "유효하지 않은 인증 토큰입니다."),
    AUTH_PROVIDER_UNSUPPORTED(HttpStatus.BAD_REQUEST, "AUTH_PROVIDER_UNSUPPORTED", "지원하지 않는 소셜 로그인입니다."),
    AUTH_SOCIAL_LOGIN_FAILED(HttpStatus.BAD_REQUEST, "AUTH_SOCIAL_LOGIN_FAILED", "소셜 로그인에 실패했습니다. 로그인을 다시 시작해 주세요."),

    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "존재하지 않는 사용자입니다."),
    DUPLICATE_USER(HttpStatus.CONFLICT, "DUPLICATE_USER", "중복된 사용자입니다."),

    ACCOUNT_WITHDRAWAL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "ACCOUNT_WITHDRAWAL_UNAVAILABLE",
        "회원 탈퇴를 일시적으로 이용할 수 없습니다. 잠시 후 내 프로필을 확인하고 최종 확인 뒤 다시 시도해 주세요."),

    INVALID_SCHEDULE_TIME(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_TIME", "올바르지 않은 일정 시간입니다."),

    FAMILY_ALREADY_JOINED(HttpStatus.CONFLICT, "FAMILY_ALREADY_JOINED", "이미 가족에 속한 사용자입니다."),
    FAMILY_NOT_FOUND(HttpStatus.NOT_FOUND, "FAMILY_NOT_FOUND", "속한 가족이 없습니다."),

    FAMILY_INVITE_CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "FAMILY_INVITE_CODE_NOT_FOUND", "유효하지 않은 초대코드입니다."),

    MISSION_NOT_FOUND(HttpStatus.NOT_FOUND, "MISSION_NOT_FOUND", "존재하지 않는 미션입니다."),
    MISSION_INVALID_STATUS(HttpStatus.CONFLICT, "MISSION_INVALID_STATUS", "현재 미션 상태에서는 할 수 없는 요청입니다."),

    INVALID_QUERY_PARAMETER(HttpStatus.BAD_REQUEST, "INVALID_QUERY_PARAMETER", "요청 조건이 올바르지 않습니다."),
    INSUFFICIENT_POINTS(HttpStatus.CONFLICT, "INSUFFICIENT_POINTS", "포인트가 부족합니다."),
    POINT_OVERFLOW(HttpStatus.CONFLICT, "POINT_OVERFLOW", "포인트가 저장 범위를 초과했습니다."),
    PRICE_CHANGED(HttpStatus.CONFLICT, "PRICE_CHANGED", "상품 가격이 변경되었습니다."),
    ITEM_NOT_FOR_SALE(HttpStatus.CONFLICT, "ITEM_NOT_FOR_SALE", "판매 중이 아닌 상품입니다."),
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT", "같은 멱등 키를 다른 요청에 사용할 수 없습니다."),

    INVALID_CHARACTER_NAME(HttpStatus.BAD_REQUEST, "INVALID_CHARACTER_NAME", "캐릭터 이름이 올바르지 않습니다."),
    CHARACTER_ALREADY_EXISTS(HttpStatus.CONFLICT, "CHARACTER_ALREADY_EXISTS", "이미 캐릭터가 있습니다."),
    CHARACTER_NOT_FOUND(HttpStatus.NOT_FOUND, "CHARACTER_NOT_FOUND", "캐릭터가 없습니다."),
    INVALID_EQUIPMENT_REQUEST(HttpStatus.BAD_REQUEST, "INVALID_EQUIPMENT_REQUEST", "장착 요청이 올바르지 않습니다."),
    CHARACTER_OR_INVENTORY_NOT_FOUND(HttpStatus.NOT_FOUND, "CHARACTER_OR_INVENTORY_NOT_FOUND", "캐릭터 또는 보유 소품을 찾을 수 없습니다."),
    EQUIP_SLOT_MISMATCH(HttpStatus.CONFLICT, "EQUIP_SLOT_MISMATCH", "소품의 장착 부위와 요청한 슬롯이 다릅니다."),
    CHARACTER_OR_ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "CHARACTER_OR_ITEM_NOT_FOUND", "캐릭터 또는 소품을 찾을 수 없습니다."),
    ITEM_ALREADY_OWNED(HttpStatus.CONFLICT, "ITEM_ALREADY_OWNED", "이미 보유한 소품입니다."),
    NO_DRAWABLE_CHARACTER_ITEM(HttpStatus.CONFLICT, "NO_DRAWABLE_CHARACTER_ITEM", "뽑을 수 있는 캐릭터 소품이 없습니다."),

    INVALID_PRODUCT_REQUEST(HttpStatus.BAD_REQUEST, "INVALID_PRODUCT_REQUEST", "상품 정보가 올바르지 않습니다."),
    INVALID_IMAGE(HttpStatus.BAD_REQUEST, "INVALID_IMAGE", "이미지 파일이 올바르지 않습니다."),
    IMAGE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "IMAGE_TOO_LARGE", "이미지가 너무 큽니다."),
    INVALID_ITEM_ID(HttpStatus.BAD_REQUEST, "INVALID_ITEM_ID", "상품 ID가 올바르지 않습니다."),
    INVALID_PURCHASE_REQUEST(HttpStatus.BAD_REQUEST, "INVALID_PURCHASE_REQUEST", "구매 요청이 올바르지 않습니다."),
    INVALID_ORDER_ID(HttpStatus.BAD_REQUEST, "INVALID_ORDER_ID", "주문 ID가 올바르지 않습니다."),
    MARKET_ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "MARKET_ITEM_NOT_FOUND", "상품을 찾을 수 없습니다."),
    MARKET_ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "MARKET_ORDER_NOT_FOUND", "구매 이력을 찾을 수 없습니다."),
    MARKET_ITEM_ALREADY_PURCHASED(HttpStatus.CONFLICT, "MARKET_ITEM_ALREADY_PURCHASED", "이미 구매한 상품입니다."),
    MAX_ITEMS_EXCEEDED(HttpStatus.CONFLICT, "MAX_ITEMS_EXCEEDED", "판매 중인 상품은 12개까지 등록할 수 있습니다."),
    ORDER_NOT_FULFILLABLE(HttpStatus.CONFLICT, "ORDER_NOT_FULFILLABLE", "지급 완료로 바꿀 수 없는 주문입니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    public static ErrorCode from(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> INVALID_REQUEST;
            case 401 -> UNAUTHORIZED;
            case 403 -> FORBIDDEN;
            case 404 -> RESOURCE_NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 409 -> CONFLICT;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            default -> status.is4xxClientError() ? INVALID_REQUEST : INTERNAL_SERVER_ERROR;
        };
    }
}
