package com.ject.oogachaka.mission.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import java.math.BigDecimal;

/** 금액 필드에서만 소수 토큰의 Long 절삭을 막고 나머지 기존 입력 처리는 유지한다. */
public class MissionRewardPointDeserializer extends ValueDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_FLOAT) {
            try {
                // 원본 숫자 문자열로 검사해 double 반올림 전에 소수부를 확인한다. 100.0은 정확한 정수다.
                return new BigDecimal(parser.getText()).longValueExact();
            } catch (ArithmeticException exception) {
                return context.reportInputMismatch(Long.class, "rewardPoint는 정수와 정확히 같은 금액으로 보내야 합니다.");
            }
        }
        return context.readValue(parser, Long.class);
    }
}
