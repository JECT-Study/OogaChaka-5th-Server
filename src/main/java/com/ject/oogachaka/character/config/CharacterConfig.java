package com.ject.oogachaka.character.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(CharacterExpProperties.class)
public class CharacterConfig {

    public CharacterConfig(CharacterExpProperties properties) {
        properties.validate();
    }
}
