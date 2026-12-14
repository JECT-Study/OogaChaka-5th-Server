package com.ject.oogachaka.global.image;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 실제 발급하는 상대 보호 주소와 종전 외부 URL·파일명을 구분한다. */
class ImageUrlsTest {

    // 발급하는 상대 경로 및 그 인코딩·점 경로 표현은 문자열로 재연결할 수 없다.
    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/images/id", "api/v1/images/id", "/api/v1/images/id?q=100%", "/api/v1/images/id#view",
        "/%61pi/v1/images/id", "/%2561pi/v1/images/id", "/api/./v1/images/id", "/api/foo/../v1/images/id",
        "/api//v1/images/id", "\\api\\v1\\images\\id"})
    void detectsProtectedImageUrl(String url) {
        assertThat(ImageUrls.isProtected(url)).isTrue();
    }

    // 기존 외부 URL·상대 파일명과 보호 경로가 아닌 URL은 변경 없이 사용할 수 있다.
    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/child.png", "book.jpg", "/images/profile.png", "https://example.com/p.png?q=1",
        "https://cdn.example/api/v1/images/id", "//cdn.example/api/v1/images/id", "https://cdn.example/p.png?next=/api/v1/images/id",
        "archive/api/v1/images/photo.jpg", "/api/v1/images-old/photo.jpg", "family photo 100%.jpg", "photo[1].jpg",
        "photo.jpg?next=/api/v1/images/id", "/API/V1/IMAGES/id", "/api/v1/images/market-items/12", "/api/v1/images/market-orders/34"})
    void keepsLegacyExternalAndRelativeUrls(String url) {
        assertThat(ImageUrls.isProtected(url)).isFalse();
    }
}
