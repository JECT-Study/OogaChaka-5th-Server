package com.ject.oogachaka.market.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 로컬 파일 저장이 상품 사진을 복사하고 지울 수 있는지, 이미지와 MIME을 한 파일로 함께 게시하는지 확인한다. */
class LocalImageStorageTest {

    private static final String ITEM_KEY = "market-items/301/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String NEXT_ITEM_KEY = "market-items/301/bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
    private static final String ORDER_KEY = "market-orders/701/cccccccc-cccc-cccc-cccc-cccccccccccc";

    @TempDir
    java.nio.file.Path directory;

    @Test
    void 저장한_사진을_주문_키로_복사한다() {
        LocalImageStorage storage = new LocalImageStorage(directory);
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 9};
        storage.store(ITEM_KEY, jpeg, "image/jpeg");
        storage.copy(ITEM_KEY, ORDER_KEY);

        ImageStorage.StoredImage copied = storage.load(ORDER_KEY);
        assertThat(copied.content()).containsExactly(jpeg);
        assertThat(copied.contentType()).isEqualTo("image/jpeg");

        storage.delete(ITEM_KEY);
        assertThat(storage.load(ORDER_KEY).content()).containsExactly(jpeg);
        storage.delete(ORDER_KEY);
        assertThat(storage.load(ORDER_KEY)).isNull();
        assertThat(Files.exists(directory.resolve(ORDER_KEY))).isFalse();
    }

    // 버전마다 파일 하나에 MIME과 바이트를 함께 두므로 MIME만 따로 남거나 바뀌는 일이 없다.
    @Test
    void 이미지와_MIME을_한_파일로_저장한다() throws Exception {
        LocalImageStorage storage = new LocalImageStorage(directory);
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 9};
        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, '\n', 1};
        storage.store(ITEM_KEY, jpeg, "image/jpeg");
        storage.store(NEXT_ITEM_KEY, png, "image/png");

        assertThat(storage.load(ITEM_KEY)).satisfies(image -> {
            assertThat(image.content()).containsExactly(jpeg);
            assertThat(image.contentType()).isEqualTo("image/jpeg");
        });
        assertThat(storage.load(NEXT_ITEM_KEY)).satisfies(image -> {
            assertThat(image.content()).containsExactly(png);
            assertThat(image.contentType()).isEqualTo("image/png");
        });
        try (Stream<java.nio.file.Path> files = Files.list(directory.resolve("market-items/301"))) {
            assertThat(files.map(file -> file.getFileName().toString()))
                .containsExactlyInAnyOrder("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        }
    }

    @Test
    void 저장소_밖을_가리키는_키는_거절한다() {
        LocalImageStorage storage = new LocalImageStorage(directory);

        assertThatThrownBy(() -> storage.load("market-items/../../etc"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.store("market-items", new byte[] {1}, "image/jpeg"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
