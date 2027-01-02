package com.ject.oogachaka.family.config;

import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 서버의 Java 검증식은 유지하고 자녀 부분 변경 스키마만 JavaScript에서도 읽을 수 있게 한다. */
@Configuration(proxyBeanMethods = false)
public class ChildProfileOpenApiConfig {

    // Java UNICODE_CHARACTER_CLASS의 공백 집합과 기본 점(.)의 줄바꿈 제한을 플래그 없이 표현한다.
    private static final String NON_BLANK_PATTERN =
        "^(?=[\\s\\S]*[^\\u0009-\\u000D\\u0020\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000])"
            + "(?![\\s\\S]*[\\n\\r\\u0085\\u2028\\u2029])[\\s\\S]*$";

    @Bean
    public OpenApiCustomizer childProfilePatternCustomizer() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
                return;
            }
            Schema<?> schema = openApi.getComponents().getSchemas().get("ChildProfileUpdateRequest");
            if (schema == null || schema.getProperties() == null) {
                return;
            }
            for (String field : new String[]{"nickname", "profileImageUrl"}) {
                Schema<?> property = schema.getProperties().get(field);
                if (property != null) {
                    property.setPattern(NON_BLANK_PATTERN);
                }
            }
        };
    }
}
