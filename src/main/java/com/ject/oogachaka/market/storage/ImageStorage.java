package com.ject.oogachaka.market.storage;

/**
 * 상품 사진 저장소. 지금은 로컬 파일이고, S3로 바꿀 때는 이 인터페이스 구현만 교체한다.
 * 키는 {@code market-items/{id}}, {@code market-orders/{id}} 형태다.
 */
public interface ImageStorage {

    void store(String key, byte[] content, String contentType);

    void copy(String sourceKey, String targetKey);

    StoredImage load(String key);

    void delete(String key);

    record StoredImage(byte[] content, String contentType) {
    }
}
