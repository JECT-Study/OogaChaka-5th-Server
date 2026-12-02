package com.ject.oogachaka.market.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** S3 연동 전의 로컬 파일 저장. 디렉터리는 운영 볼륨이 아니며 인프라 교체 대상이다. */
@Component
public class LocalImageStorage implements ImageStorage {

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
        Path typeFile = typePath(target);
        Path contentTemporary = target.resolveSibling(target.getFileName() + ".tmp");
        Path typeTemporary = target.resolveSibling(target.getFileName() + ".type.tmp");
        Path contentBackup = target.resolveSibling(target.getFileName() + ".bak");
        Path typeBackup = target.resolveSibling(target.getFileName() + ".type.bak");
        try {
            Files.createDirectories(target.getParent());
            Files.write(contentTemporary, content);
            Files.writeString(typeTemporary, contentType);
            boolean hadContent = Files.exists(target);
            boolean hadType = Files.exists(typeFile);
            if (hadContent) {
                Files.move(target, contentBackup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            if (hadType) {
                Files.move(typeFile, typeBackup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            try {
                Files.move(contentTemporary, target, StandardCopyOption.ATOMIC_MOVE);
                Files.move(typeTemporary, typeFile, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException moveFailure) {
                Files.deleteIfExists(target);
                Files.deleteIfExists(typeFile);
                if (hadContent) {
                    Files.move(contentBackup, target, StandardCopyOption.ATOMIC_MOVE);
                }
                if (hadType) {
                    Files.move(typeBackup, typeFile, StandardCopyOption.ATOMIC_MOVE);
                }
                throw moveFailure;
            }
            Files.deleteIfExists(contentBackup);
            Files.deleteIfExists(typeBackup);
        } catch (IOException exception) {
            try {
                Files.deleteIfExists(contentTemporary);
                Files.deleteIfExists(typeTemporary);
            } catch (IOException ignored) {
                exception.addSuppressed(ignored);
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
        try {
            if (!Files.isRegularFile(target)) {
                return null;
            }
            String contentType = Files.isRegularFile(typePath(target))
                ? Files.readString(typePath(target)).trim()
                : "application/octet-stream";
            return new StoredImage(Files.readAllBytes(target), contentType);
        } catch (IOException exception) {
            throw new IllegalStateException("상품 이미지를 읽지 못했습니다.", exception);
        }
    }

    @Override
    public void delete(String key) {
        Path target = path(key);
        try {
            Files.deleteIfExists(target);
            Files.deleteIfExists(typePath(target));
        } catch (IOException exception) {
            throw new IllegalStateException("상품 이미지를 지우지 못했습니다.", exception);
        }
    }

    private Path path(String key) {
        if (key == null || !key.matches("[a-z0-9-]+/[0-9]+")) {
            throw new IllegalArgumentException("이미지 키가 올바르지 않습니다.");
        }
        Path resolved = root.resolve(key).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("이미지 키가 올바르지 않습니다.");
        }
        return resolved;
    }

    private static Path typePath(Path content) {
        return content.resolveSibling(content.getFileName() + ".type");
    }
}
