package com.ject.oogachaka.global.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 미션의 한국 날짜 판단에 쓰는 Clock과 마감 알림 예약의 시간대를 제공한다. */
@Configuration
@EnableScheduling
public class TimeConfig {

    public static final String ZONE = "Asia/Seoul";

    @Bean
    public Clock clock() {
        return Clock.system(ZoneId.of(ZONE));
    }
}
