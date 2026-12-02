package com.ject.oogachaka.market.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 로컬 파일 저장이 상품 사진을 복사하고 지울 수 있는지 확인한다. */
class LocalImageStorageTest {

    @TempDir
    java.nio.file.Path directory;

    @Test
    void 저장한_사진을_주문_키로_복사한다() {
        LocalImageStorage storage = new LocalImageStorage(directory);
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 9};
        storage.store("market-items/301", jpeg, "image/jpeg");
        storage.copy("market-items/301", "market-orders/701");

        ImageStorage.StoredImage copied = storage.load("market-orders/701");
        assertThat(copied.content()).containsExactly(jpeg);
        assertThat(copied.contentType()).isEqualTo("image/jpeg");

        storage.store("market-items/301", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1}, "image/jpeg");
        assertThat(storage.load("market-orders/701").content()).containsExactly(jpeg);
        storage.delete("market-orders/701");
        assertThat(storage.load("market-orders/701")).isNull();
        assertThat(Files.exists(directory.resolve("market-orders/701"))).isFalse();
    }
}
