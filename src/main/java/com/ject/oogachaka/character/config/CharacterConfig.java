package com.ject.oogachaka.character.config;

import java.util.Random;
import java.util.random.RandomGenerator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({CharacterExpProperties.class, CharacterGachaProperties.class})
public class CharacterConfig {

    public CharacterConfig(CharacterExpProperties expProperties, CharacterGachaProperties gachaProperties) {
        expProperties.validate();
        gachaProperties.validate();
    }

    /**
     * 미션 경험치와 소품 가챠 추첨용. java.util.Random은 nextInt가 동기화되어 동시 지급에도 안전하다.
     * 테스트는 CharacterService에 고정 값을 주는 구현을 넘긴다.
     */
    @Bean
    public RandomGenerator characterExpRandom() {
        return new Random();
    }
}
