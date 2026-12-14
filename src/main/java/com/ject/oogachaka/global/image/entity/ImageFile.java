package com.ject.oogachaka.global.image.entity;

import com.ject.oogachaka.global.entity.BaseCreatedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 이미지 메타데이터. 본문은 목록 조회와 분리된 ImageContent에 저장한다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ImageFile extends BaseCreatedEntity {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false)
    private Long ownerUserId;

    @Column(nullable = false, length = 32)
    private String contentType;

    @Column(nullable = false)
    private int byteSize;

    @Column(nullable = false)
    private int width;

    @Column(nullable = false)
    private int height;

    public static ImageFile create(Long ownerUserId, String contentType, int byteSize, int width, int height) {
        return new ImageFile(UUID.randomUUID().toString(), ownerUserId, contentType, byteSize, width, height);
    }
}
