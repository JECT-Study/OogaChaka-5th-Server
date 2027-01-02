package com.ject.oogachaka.character.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 가챠 가격 설정의 기동 시 검증 경계(1 이상)를 확인한다. */
class CharacterGachaPropertiesTest {

    // 0이나 음수 가격은 포인트를 차감하지 않거나 오히려 늘리는 뽑기가 되므로 기동 시 설정 오류로 막는다.
    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE})
    void 가격이_1보다_작으면_거절한다(long price) {
        CharacterGachaProperties properties = new CharacterGachaProperties();
        properties.setPrice(price);

        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);
    }

    // 경계값인 가격 1은 기동을 막지 않는다.
    @Test
    void 가격이_1이면_허용한다() {
        CharacterGachaProperties properties = new CharacterGachaProperties();
        properties.setPrice(1);

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }
}
