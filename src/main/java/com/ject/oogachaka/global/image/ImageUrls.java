package com.ject.oogachaka.global.image;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.springframework.web.util.UriUtils;

/** 기존 외부 URL 입력과 서버가 발급하는 보호 이미지 주소의 구분. */
public final class ImageUrls {

    public static final String PATH = "/api/v1/images";

    private ImageUrls() {
    }

    public static String fromId(String id) {
        return PATH + "/" + id;
    }

    public static boolean isProtected(String url) {
        if (url == null) {
            return false;
        }
        try {
            // 서버는 origin 없는 상대 주소만 발급한다. 외부 origin을 우리 서버라고 추정하지 않는다.
            URI reference = URI.create(url.strip().split("[?#]", 2)[0].replace('\\', '/'));
            if (reference.isAbsolute() || reference.getRawAuthority() != null) {
                return false;
            }
            String decoded = reference.getRawPath();
            // 중첩 인코딩도 짧아지는 동안만 해제한다. 기존 URL은 저장할 때 바꾸지 않는다.
            while (decoded.contains("%")) {
                String next = UriUtils.decode(decoded, StandardCharsets.UTF_8);
                if (next.equals(decoded)) {
                    break;
                }
                decoded = next;
            }
            String normalized = URI.create("/" + decoded.replaceAll("/+", "/").replaceFirst("^/", ""))
                .normalize().getPath();
            return normalized.startsWith(PATH + "/")
                && normalized.indexOf('/', PATH.length() + 1) < 0;
        } catch (IllegalArgumentException exception) {
            // 기존 문자열 필드는 URI 문법 검증을 요구하지 않았다(예: family photo 100%.jpg).
            return false;
        }
    }
}
