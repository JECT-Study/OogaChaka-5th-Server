package com.ject.oogachaka.mission.dto;

import java.math.BigDecimal;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** 두 인증 DTO의 버전 필드에서만 원본 소수 숫자의 정수 절삭을 막는다. */
public class MissionConditionVersionDeserializer extends ValueDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_FLOAT) {
            try {
                return new BigDecimal(parser.getText()).longValueExact();
            } catch (ArithmeticException exception) {
                return context.reportInputMismatch(Long.class, "expectedConditionVersion은 정수와 정확히 같은 값이어야 합니다.");
            }
        }
        return context.readValue(parser, Long.class);
    }
}
