package com.ject.oogachaka.family.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ject.oogachaka.family.dto.ChildProfileUpdateRequest;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 실제 모델 변환 결과에서 자녀 입력 스키마만 보완하며 서버 검증식과 선택 입력을 보존하는지 확인한다. */
class ChildProfileOpenApiConfigTest {

    // Java 전용 플래그를 문서에 내보내지 않고 전각 공백·NBSP·줄바꿈 판정과 생략 계약을 유지한다.
    @Test
    void 자녀_문서의_공백_검증식은_서버와_같은_입력을_허용한다() throws Exception {
        var schemas = ModelConverters.getInstance().read(ChildProfileUpdateRequest.class);
        var openApi = new OpenAPI().components(new Components().schemas(schemas)
            .addSchemas("OtherRequest", new StringSchema().pattern("(?U).*\\S.*")));
        Schema<?> child = schemas.get("ChildProfileUpdateRequest");
        var required = child.getRequired();

        new ChildProfileOpenApiConfig().childProfilePatternCustomizer().customise(openApi);

        for (String field : List.of("nickname", "profileImageUrl")) {
            var constraint = ChildProfileUpdateRequest.class.getDeclaredField(field)
                .getAnnotation(jakarta.validation.constraints.Pattern.class);
            int flags = 0;
            for (var flag : constraint.flags()) {
                flags |= flag.getValue();
            }
            var reference = Pattern.compile(constraint.regexp(), flags);
            Schema<?> property = child.getProperties().get(field);
            assertThat(property.getPattern()).doesNotContain("(?U)");
            var documented = Pattern.compile(property.getPattern());
            for (String input : List.of("차카", " 차카 ", "", " ", "\t", "\u3000", "\u00a0",
                "\u0085", "\u2007", "\u202f", "\ufeff", "\n차카", "차카\n", "가\r나", "가\u2028나")) {
                assertThat(documented.matcher(input).find()).as("%s 입력 %s", field, input)
                    .isEqualTo(reference.matcher(input).matches());
            }
        }
        assertThat(child.getRequired()).isEqualTo(required);
        assertThat(child.getProperties().get("nickname").getMaxLength()).isEqualTo(30);
        assertThat(child.getProperties().get("profileImageUrl").getMaxLength()).isEqualTo(2048);
        assertThat(openApi.getComponents().getSchemas().get("OtherRequest").getPattern()).isEqualTo("(?U).*\\S.*");
    }
}
