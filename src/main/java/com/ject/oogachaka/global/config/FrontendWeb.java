package com.ject.oogachaka.global.config;

import java.net.URI;

/** 공식 웹의 CORS 출처와 제공자 콘솔에 등록할 고정 콜백 주소다. */
public final class FrontendWeb {

    public static final String ORIGIN = "https://oogachaka.app";
    public static final URI GOOGLE_CALLBACK = URI.create("https://oogachaka.app/auth/callback/google");
    public static final URI KAKAO_CALLBACK = URI.create("https://oogachaka.app/auth/callback/kakao");

    private FrontendWeb() {
    }
}
