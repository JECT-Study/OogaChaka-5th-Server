package com.ject.oogachaka.global.image.controller;

import com.ject.oogachaka.global.config.OpenApiConfig;
import com.ject.oogachaka.global.image.ImageUrls;
import com.ject.oogachaka.global.image.service.ImageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(ImageUrls.PATH)
@RequiredArgsConstructor
@Tag(name = "이미지", description = "프로필·미션에 연결된 보호 이미지 본문")
public class ImageController {

    private final ImageService imageService;

    @GetMapping("/{id}")
    @Operation(summary = "이미지 본문 조회",
        description = "Bearer 인증 필수. 현재 프로필 본인·같은 가족, 미션의 현재 가족 부모·담당 자녀만 읽는다. "
            + "존재하지 않거나 연결이 없거나 권한이 없으면 404 RESOURCE_NOT_FOUND다. 응답은 JSON이 아닌 PNG/JPEG 원본 바이트다.",
        security = @SecurityRequirement(name = OpenApiConfig.BEARER))
    @ApiResponse(responseCode = "200", description = "저장된 이미지 원본 바이트", content = {
        @Content(mediaType = MediaType.IMAGE_PNG_VALUE, schema = @Schema(type = "string", format = "binary")),
        @Content(mediaType = MediaType.IMAGE_JPEG_VALUE, schema = @Schema(type = "string", format = "binary"))})
    public ResponseEntity<byte[]> getImage(@Parameter(hidden = true) @AuthenticationPrincipal Long userId, @PathVariable String id) {
        var image = imageService.getImage(userId, id);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(image.contentType()))
            .contentLength(image.content().length)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .header("X-Content-Type-Options", "nosniff")
            .body(image.content());
    }
}
