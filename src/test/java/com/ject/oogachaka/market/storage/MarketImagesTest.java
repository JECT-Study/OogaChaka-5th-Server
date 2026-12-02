package com.ject.oogachaka.market.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import org.junit.jupiter.api.Test;

/** 상품 사진의 시그니처·형식·크기 검사를 검증한다. */
class MarketImagesTest {

    @Test
    void jpeg_시그니처와_형식이_같으면_통과한다() {
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};
        assertThat(MarketImages.requireImage(jpeg, "image/jpeg")).isEqualTo("image/jpeg");
    }

    @Test
    void 형식과_시그니처가_다르거나_너무_크면_거절한다() {
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1};
        assertThatThrownBy(() -> MarketImages.requireImage(jpeg, "image/png"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertThatThrownBy(() -> MarketImages.requireImage(new byte[] {1, 2, 3}, "image/jpeg"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_IMAGE);
        assertThatThrownBy(() -> MarketImages.requireImage(new byte[MarketImages.MAX_BYTES + 1], "image/jpeg"))
            .extracting(exception -> ((BusinessException) exception).getErrorCode())
            .isEqualTo(ErrorCode.IMAGE_TOO_LARGE);
    }
}
