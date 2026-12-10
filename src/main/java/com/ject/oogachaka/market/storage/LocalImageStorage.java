package com.ject.oogachaka.market.storage;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * S3 연동 전의 로컬 파일 저장. 디렉터리는 운영 볼륨이 아니며 인프라 교체 대상이다.
 * 한 키는 파일 하나이고, 첫 줄에 MIME, 그 뒤에 이미지 바이트를 둔다. 임시 파일에 모두 쓴 뒤 원자적으로 옮겨
 * 이미지와 MIME이 함께 게시된다.
 */
@Component
public class LocalImageStorage implements ImageStorage {

    private static final int MAX_CONTENT_TYPE_LENGTH = 127;
    private static final byte SEPARATOR = '\n';

    private final Path root;

    @Autowired
    public LocalImageStorage(@Value("${app.market.image-dir:./data/market-images}") String directory) {
        this(Path.of(directory));
    }

    LocalImageStorage(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    @Override
    public void store(String key, byte[] content, String contentType) {
        Path target = path(key);
        byte[] header = header(contentType);
        Path temporary = null;
        try {
            Files.createDirectories(target.getParent());
            temporary = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
            try (OutputStream output = Files.newOutputStream(temporary)) {
                output.write(header);
                output.write(content);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException exception) {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    exception.addSuppressed(ignored);
                }
            }
            throw new IllegalStateException("상품 이미지를 저장하지 못했습니다.", exception);
        }
    }

    @Override
    public void copy(String sourceKey, String targetKey) {
        StoredImage image = load(sourceKey);
        if (image == null) {
            throw new IllegalStateException("복사할 상품 이미지가 없습니다.");
        }
        store(targetKey, image.content(), image.contentType());
    }

    @Override
    public StoredImage load(String key) {
        Path target = path(key);
        byte[] stored;
        try {
            stored = Files.readAllBytes(target);
        } catch (NoSuchFileException exception) {
            return null;
        } catch (IOException exception) {
            throw new IllegalStateException("상품 이미지를 읽지 못했습니다.", exception);
        }
        int separator = separatorIndex(stored);
        if (separator < 1) {
            throw new IllegalStateException("상품 이미지 파일 형식이 올바르지 않습니다.");
        }
        String contentType = new String(stored, 0, separator, StandardCharsets.US_ASCII);
        return new StoredImage(Arrays.copyOfRange(stored, separator + 1, stored.length), contentType);
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(path(key));
        } catch (IOException exception) {
            throw new IllegalStateException("상품 이미지를 지우지 못했습니다.", exception);
        }
    }

    private Path path(String key) {
        if (key == null || !key.matches("[a-z0-9-]+(/[a-z0-9-]+)+")) {
            throw new IllegalArgumentException("이미지 키가 올바르지 않습니다.");
        }
        Path resolved = root.resolve(key).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("이미지 키가 올바르지 않습니다.");
        }
        return resolved;
    }

    private static byte[] header(String contentType) {
        if (contentType == null || contentType.length() > MAX_CONTENT_TYPE_LENGTH
            || !contentType.matches("[a-z0-9.+-]+/[a-z0-9.+-]+")) {
            throw new IllegalArgumentException("이미지 MIME이 올바르지 않습니다.");
        }
        return (contentType + (char) SEPARATOR).getBytes(StandardCharsets.US_ASCII);
    }

    private static int separatorIndex(byte[] stored) {
        int limit = Math.min(stored.length, MAX_CONTENT_TYPE_LENGTH + 1);
        for (int index = 0; index < limit; index++) {
            if (stored[index] == SEPARATOR) {
                return index;
            }
        }
        return -1;
    }
}
