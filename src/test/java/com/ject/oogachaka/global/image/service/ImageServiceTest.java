package com.ject.oogachaka.global.image.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.entity.ImageContent;
import com.ject.oogachaka.global.image.entity.ImageFile;
import com.ject.oogachaka.global.image.repository.ImageContentRepository;
import com.ject.oogachaka.global.image.repository.ImageFileRepository;
import com.ject.oogachaka.global.response.code.ErrorCode;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

/** 실제 PNG/JPEG 디코딩과 저장 전 검증을 확인한다. DB 저장·트랜잭션·서블릿 한도는 별도 실DB 검사 대상이다. */
@ExtendWith(MockitoExtension.class)
class ImageServiceTest {

    @Mock private ImageFileRepository files;
    @Mock private ImageContentRepository contents;
    @InjectMocks private ImageService service;

    // 실제 JPEG·PNG와 64 KiB 초과 PNG를 원래 바이트와 검출한 타입으로 저장한다.
    @ParameterizedTest
    @CsvSource({"small.png,image/png", "small.jpg,image/jpeg", "large.png,image/png"})
    void storesDecodedImageWithoutChangingBytes(String name, String contentType) throws Exception {
        byte[] bytes = fixture(name);
        when(files.save(any())).thenAnswer(call -> call.getArgument(0));

        String id = service.store(7L, new MockMultipartFile("file", name, contentType, bytes));

        var metadata = ArgumentCaptor.forClass(ImageFile.class);
        var binary = ArgumentCaptor.forClass(ImageContent.class);
        verify(files).save(metadata.capture());
        verify(contents).save(binary.capture());
        assertThat(metadata.getValue().getContentType()).isEqualTo(contentType);
        assertThat(metadata.getValue().getByteSize()).isEqualTo(bytes.length);
        assertThat(metadata.getValue().getOwnerUserId()).isEqualTo(7L);
        assertThat(binary.getValue().getId()).isEqualTo(id);
        assertThat(binary.getValue().getContent()).isEqualTo(bytes);
        if (name.equals("large.png")) assertThat(bytes.length).isGreaterThan(65536);
    }

    // 유효한 PNG 보조 청크를 더한 정확히 5 MiB 파일은 허용하며 1바이트 초과는 저장 전에 거절한다.
    @Test
    void acceptsExactByteLimitAndRejectsOneByteOver() throws Exception {
        when(files.save(any())).thenAnswer(call -> call.getArgument(0));
        byte[] exact = pngOfSize(ImageService.MAX_BYTES);
        service.store(7L, new MockMultipartFile("file", "exact.png", "image/png", exact));
        assertFailure(new MockMultipartFile("file", "over.png", "image/png", pngOfSize(ImageService.MAX_BYTES + 1)),
            ErrorCode.IMAGE_TOO_LARGE);
    }

    // 빈 파일, 위장 타입, 허용하지 않는 형식과 손상된 본문은 메타데이터·본문을 남기지 않는다.
    @Test
    void rejectsEmptyDisallowedMismatchedAndCorruptFiles() throws Exception {
        assertFailure(new MockMultipartFile("file", "empty.png", "image/png", new byte[0]), ErrorCode.INVALID_REQUEST);
        assertFailure(new MockMultipartFile("file", "x.svg", "image/svg+xml", "<svg/>".getBytes()), ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertFailure(new MockMultipartFile("file", "x.gif", "image/gif", fixture("small.png")), ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertFailure(new MockMultipartFile("file", "x.png", null, fixture("small.png")), ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        assertFailure(new MockMultipartFile("file", "x.png", "image/jpeg", fixture("small.png")), ErrorCode.INVALID_REQUEST);
        assertFailure(new MockMultipartFile("file", "x.png", "image/png", "not an image".getBytes()), ErrorCode.INVALID_REQUEST);
        byte[] truncated = java.util.Arrays.copyOf(fixture("large.png"), 40);
        assertFailure(new MockMultipartFile("file", "x.png", "image/png", truncated), ErrorCode.INVALID_REQUEST);
        verifyNoInteractions(files, contents);
    }

    // 4096픽셀 경계는 실제 디코딩해 허용하고 4097픽셀 헤더는 저장 전에 거절한다.
    @Test
    void enforcesDecodedDimensionBoundary() throws Exception {
        when(files.save(any())).thenAnswer(call -> call.getArgument(0));
        for (int width : new int[] {4096, 4097}) {
            var output = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(width, 1, BufferedImage.TYPE_INT_RGB), "png", output);
            var file = new MockMultipartFile("file", "wide.png", "image/png", output.toByteArray());
            if (width == 4096) service.store(7L, file);
            else assertFailure(file, ErrorCode.INVALID_REQUEST);
        }
    }

    // 가로 1024의 정상 헤더·대부분 본문이 남아 있어도 마지막 부분이 잘린 PNG/JPEG는 저장하지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void rejectsLateCorruptionAfterReadingImageHeader(String format) throws Exception {
        var image = new BufferedImage(1024, 64, BufferedImage.TYPE_3BYTE_BGR);
        new java.util.Random(69).nextBytes(((DataBufferByte) image.getRaster().getDataBuffer()).getData());
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        byte[] valid = output.toByteArray();
        byte[] truncated = java.util.Arrays.copyOf(valid, valid.length * 9 / 10);

        assertFailure(new MockMultipartFile("file", "late." + format, "image/" + format, truncated), ErrorCode.INVALID_REQUEST);

        verifyNoInteractions(files, contents);
    }

    // 읽기 권한이 없는 ID는 본문 리포지토리와 메타데이터 조회를 시작하지 않는다.
    @Test
    void unauthorizedReadNeverLoadsBinary() {
        assertThatThrownBy(() -> service.getImage(8L, "someone-elses-id"))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        verifyNoInteractions(contents);
    }

    private void assertFailure(MockMultipartFile file, ErrorCode code) {
        assertThatThrownBy(() -> service.store(7L, file)).isInstanceOfSatisfying(BusinessException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
    }

    public static byte[] fixture(String name) throws IOException {
        try (var stream = ImageServiceTest.class.getResourceAsStream("/images/" + name)) {
            if (stream == null) throw new IOException("fixture missing");
            return stream.readAllBytes();
        }
    }

    public static byte[] pngOfSize(int size) throws IOException {
        byte[] png = fixture("small.png");
        int dataSize = size - png.length - 12;
        byte[] data = new byte[dataSize];
        java.util.Arrays.fill(data, (byte) 'a');
        byte[] keyword = "Comment\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(keyword, 0, data, 0, keyword.length);
        byte[] type = "tEXt".getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(data);
        return ByteBuffer.allocate(size).put(png, 0, png.length - 12).putInt(dataSize).put(type).put(data)
            .putInt((int) crc.getValue()).put(png, png.length - 12, 12).array();
    }
}
