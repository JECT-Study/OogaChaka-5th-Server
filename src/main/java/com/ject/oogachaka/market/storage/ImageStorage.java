package com.ject.oogachaka.market.storage;

/**
 * 상품 사진 저장소. 지금은 로컬 파일이고, S3로 바꿀 때는 이 인터페이스 구현만 교체한다.
 * 키는 {@code market-items/{id}/{version}}, {@code market-orders/{id}/{version}} 형태다.
 * 사진을 바꿀 때는 새 버전 키에 저장하고 DB가 그 키를 가리키게 하므로, 이미 저장한 키를 덮어쓰지 않는다.
 * 이미지와 MIME은 한 단위로 게시되어 읽는 쪽은 둘을 함께 보거나 아무것도 보지 않는다.
 */
public interface ImageStorage {

    void store(String key, byte[] content, String contentType);

    void copy(String sourceKey, String targetKey);

    StoredImage load(String key);

    void delete(String key);

    record StoredImage(byte[] content, String contentType) {
    }
}
