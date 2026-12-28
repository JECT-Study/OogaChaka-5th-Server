package com.ject.oogachaka.character.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 캐릭터 소품 가챠 1회 가격. 포인트 차감은 1 이상이어야 하므로 0 이하 가격은 기동 시 막는다.
 * 가격은 멱등 지문에 넣지 않는다. 가격을 바꿔도 같은 멱등 키의 재요청은 최초 응답(당시 차감 금액 포함)을 그대로 받는다.
 */
@ConfigurationProperties(prefix = "app.character.gacha")
public class CharacterGachaProperties {

    private long price = 100L;

    public long getPrice() {
        return price;
    }

    public void setPrice(long price) {
        this.price = price;
    }

    public void validate() {
        if (price < 1) {
            throw new IllegalStateException("app.character.gacha.price는 1 이상이어야 합니다.");
        }
    }
}
