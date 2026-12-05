package com.ject.oogachaka.market.storage;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;

/** 상품 사진의 크기와 JPEG/PNG/WebP 시그니처를 검사한다. */
public final class MarketImages {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_ACTIVE_ITEMS = 12;
    public static final int MAX_NAME_LENGTH = 64;
    public static final int MAX_MESSAGE_LENGTH = 255;
    public static final int MAX_DESCRIPTION_LENGTH = 2000;
    public static final long MAX_PRICE = Integer.MAX_VALUE;

    private MarketImages() {
    }

    /** 선언한 형식과 파일 시그니처가 같으면 그 MIME을 반환한다. */
    public static String requireImage(byte[] content, String contentType) {
        if (content == null || content.length == 0) {
            throw new BusinessException(ErrorCode.INVALID_IMAGE);
        }
        if (content.length > MAX_BYTES) {
            throw new BusinessException(ErrorCode.IMAGE_TOO_LARGE);
        }
        String detected = detect(content);
        if (detected == null) {
            throw new BusinessException(ErrorCode.INVALID_IMAGE);
        }
        if (!detected.equals(normalize(contentType))) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        }
        return detected;
    }

    private static String detect(byte[] content) {
        if (content.length >= 3 && (content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xD8 && (content[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (content.length >= 8
            && (content[0] & 0xFF) == 0x89 && content[1] == 0x50 && content[2] == 0x4E && content[3] == 0x47
            && content[4] == 0x0D && content[5] == 0x0A && content[6] == 0x1A && content[7] == 0x0A) {
            return "image/png";
        }
        if (content.length >= 12
            && content[0] == 'R' && content[1] == 'I' && content[2] == 'F' && content[3] == 'F'
            && content[8] == 'W' && content[9] == 'E' && content[10] == 'B' && content[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static String normalize(String contentType) {
        if (contentType == null) {
            return "";
        }
        int separator = contentType.indexOf(';');
        String mime = separator < 0 ? contentType : contentType.substring(0, separator);
        return mime.trim().toLowerCase();
    }
}
