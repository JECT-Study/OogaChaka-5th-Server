package com.ject.oogachaka.user.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 신규 탈퇴 실행만 제어한다. 이미 중지된 계정의 접근 차단과 재가입 분리는 항상 적용한다. */
@ConfigurationProperties(prefix = "app.account-withdrawal")
public record AccountWithdrawalProperties(@DefaultValue("false") boolean enabled) {
}
