package com.ject.oogachaka.family.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.exc.InvalidNullException;
import tools.jackson.databind.json.JsonMapper;

/** 실제 DTO의 Jackson 역직렬화와 Validator 제약을 검사한다. HTTP 오류 매핑·실행 시간은 검증하지 않는다. */
class ChildProfileUpdateRequestTest {
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private final JsonMapper mapper = JsonMapper.builder().build();

    // 두 필드를 생략한 요청은 null 거부나 필수값 제약에 걸리지 않아 기존 값 유지로 전달된다.
    @Test
    void 빈_객체의_생략값은_검증을_통과한다() throws Exception {
        var request = mapper.readValue("{}", ChildProfileUpdateRequest.class);
        assertThat(request.getNickname()).isNull();
        assertThat(request.getProfileImageUrl()).isNull();
        assertThat(VALIDATOR.validate(request)).isEmpty();
    }

    // 명시한 null은 생략으로 바꾸지 않고 해당 필드의 실제 JsonSetter에서 역직렬화를 거부한다.
    @ParameterizedTest
    @ValueSource(strings = {"nickname", "profileImageUrl"})
    void 명시한_null은_생략과_구분한다(String field) {
        assertThatThrownBy(() -> mapper.readValue("{\"" + field + "\":null}", ChildProfileUpdateRequest.class))
            .isInstanceOf(InvalidNullException.class);
    }

    // 길이 안의 빈 문자열·유니코드 공백만 있는 값은 Size가 아닌 실제 Pattern 제약으로 거부한다.
    @ParameterizedTest
    @MethodSource("blankInputs")
    void 공백만_있는_입력은_두_필드에서_거부한다(String field, String value) throws Exception {
        assertConstraint(request(field, value), field, Pattern.class);
    }

    // Java 기본 점이 제외하는 다섯 줄바꿈은 앞·중간·끝 어디에 있어도 실제 DTO에서 거부한다.
    @ParameterizedTest
    @MethodSource("lineBreakInputs")
    void 줄바꿈이_포함된_입력을_거부한다(String field, String value) throws Exception {
        assertConstraint(request(field, value), field, Pattern.class);
    }

    // 앞뒤 공백과 Unicode 공백이 아닌 제어문자·BOM은 잘라내지 않고 허용된 원문 그대로 전달한다.
    @ParameterizedTest
    @MethodSource("preservedInputs")
    void 허용한_원문과_반대쪽_필드의_생략을_보존한다(String field, String value) throws Exception {
        var request = request(field, value);
        assertThat(VALIDATOR.validate(request)).isEmpty();
        assertThat(field.equals("nickname") ? request.getNickname() : request.getProfileImageUrl()).isEqualTo(value);
        assertThat(field.equals("nickname") ? request.getProfileImageUrl() : request.getNickname()).isNull();
    }

    // 실제 Size는 UTF-16 단위를 세어 닉네임30·사진2048과 이모지 쌍의 경계만 허용한다.
    @ParameterizedTest
    @MethodSource("lengthInputs")
    void 두_필드의_UTF16_길이_경계를_유지한다(String field, String value, boolean accepted) throws Exception {
        var request = request(field, value);
        if (accepted) {
            assertThat(VALIDATOR.validate(request)).isEmpty();
        } else {
            assertConstraint(request, field, Size.class);
        }
    }

    // 실제 제약 평가에 사용한 팩터리를 클래스 종료 시 해제한다.
    @AfterAll
    static void closeValidatorFactory() {
        FACTORY.close();
    }

    private ChildProfileUpdateRequest request(String field, String value) throws Exception {
        return mapper.readValue(mapper.writeValueAsString(Map.of(field, value)), ChildProfileUpdateRequest.class);
    }

    private void assertConstraint(ChildProfileUpdateRequest request, String field, Class<?> annotation) {
        var violations = VALIDATOR.validate(request);
        assertThat(violations).hasSize(1);
        var violation = violations.iterator().next();
        assertThat(violation.getPropertyPath().toString()).isEqualTo(field);
        assertThat(violation.getConstraintDescriptor().getAnnotation().annotationType()).isEqualTo(annotation);
    }

    private static Stream<Arguments> blankInputs() {
        return Stream.of("nickname", "profileImageUrl").flatMap(field ->
            Stream.of("", " ", "\t", "\u3000", "\u00a0", "\u0085", "\u1680", "\u2007", "\u202f", "\u205f")
                .map(value -> Arguments.of(field, value)));
    }

    private static Stream<Arguments> lineBreakInputs() {
        return Stream.of("nickname", "profileImageUrl").flatMap(field ->
            Stream.of("\n", "\r", "\u0085", "\u2028", "\u2029").flatMap(separator ->
                Stream.of(separator + "차카", "차" + separator + "카", "차카" + separator)
                    .map(value -> Arguments.of(field, value))));
    }

    private static Stream<Arguments> preservedInputs() {
        return Stream.of("nickname", "profileImageUrl").flatMap(field ->
            Stream.of("차카", " 차카 ", "\u001c\u001d\u001e\u001f", "\ufeff", " \u2007차카\u202f ")
                .map(value -> Arguments.of(field, value)));
    }

    private static Stream<Arguments> lengthInputs() {
        String url = "https://example.com/";
        return Stream.of(
            Arguments.of("nickname", "가".repeat(30), true),
            Arguments.of("nickname", "가".repeat(31), false),
            Arguments.of("nickname", "😀".repeat(15), true),
            Arguments.of("nickname", "😀".repeat(16), false),
            Arguments.of("profileImageUrl", url + "a".repeat(2048 - url.length()), true),
            Arguments.of("profileImageUrl", url + "a".repeat(2049 - url.length()), false),
            Arguments.of("profileImageUrl", "😀".repeat(1024), true),
            Arguments.of("profileImageUrl", "😀".repeat(1025), false));
    }
}
