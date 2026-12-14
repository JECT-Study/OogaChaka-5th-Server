package com.ject.oogachaka.global.image.service;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.entity.ImageContent;
import com.ject.oogachaka.global.image.entity.ImageFile;
import com.ject.oogachaka.global.image.repository.ImageContentRepository;
import com.ject.oogachaka.global.image.repository.ImageFileRepository;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ImageService {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_DIMENSION = 4096;
    private static final int VALIDATION_WIDTH = 512;

    private final ImageFileRepository imageFileRepository;
    private final ImageContentRepository imageContentRepository;

    /** 호출한 도메인에서 권한을 확인한 뒤, 연결 변경과 같은 트랜잭션에서만 저장한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String store(Long ownerUserId, MultipartFile file) {
        if (file.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        if (file.getSize() > MAX_BYTES) {
            throw new BusinessException(ErrorCode.IMAGE_TOO_LARGE);
        }
        String contentType = file.getContentType();
        if (!"image/png".equals(contentType) && !"image/jpeg".equals(contentType)) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        }

        ImageReader reader = null;
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length == 0 || bytes.length != file.getSize()) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST);
            }
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) {
                    throw new BusinessException(ErrorCode.INVALID_REQUEST);
                }
                reader = readers.next();
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                String detectedType = switch (format) {
                    case "png" -> "image/png";
                    case "jpeg", "jpg" -> "image/jpeg";
                    default -> "";
                };
                if (!contentType.equals(detectedType)) {
                    throw new BusinessException(ErrorCode.INVALID_REQUEST);
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_DIMENSION || height > MAX_DIMENSION) {
                    throw new BusinessException(ErrorCode.INVALID_REQUEST);
                }
                boolean[] warned = {false};
                reader.addIIOReadWarningListener((source, warning) -> warned[0] = true);
                // 모든 원본 행을 디코딩하되 검증용 출력의 가로만 줄여 큰 픽셀 배열을 만들지 않는다.
                var readParam = reader.getDefaultReadParam();
                readParam.setSourceSubsampling((width + VALIDATION_WIDTH - 1) / VALIDATION_WIDTH, 1, 0, 0);
                if (reader.read(0, readParam) == null || warned[0]) {
                    throw new BusinessException(ErrorCode.INVALID_REQUEST);
                }
                ImageFile image = imageFileRepository.save(ImageFile.create(ownerUserId, contentType, bytes.length, width, height));
                imageContentRepository.save(ImageContent.create(image.getId(), bytes));
                return image.getId();
            }
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        } finally {
            if (reader != null) {
                reader.dispose();
            }
        }
    }

    public ImageContentResponse getImage(Long userId, String id) {
        if (imageFileRepository.countReadable(id, userId) == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        ImageFile image = imageFileRepository.findById(id)
            .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        ImageContent content = imageContentRepository.findById(id)
            .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        return new ImageContentResponse(image.getContentType(), content.getContent());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteIfUnlinked(String id) {
        if (id != null) {
            imageFileRepository.deleteIfUnlinked(id);
        }
    }

    public record ImageContentResponse(String contentType, byte[] content) {
    }
}
