package com.ject.oogachaka.user.service;

import com.ject.oogachaka.auth.service.SocialAccountService;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.notification.service.PushRegistrationService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 이용 중지·소셜 연결 종료·푸시 등록 삭제를 하나의 DB 트랜잭션으로 묶는다. 외부 호출은 하지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserWithdrawalService {

    private final FamilyService familyService;
    private final SocialAccountService socialAccountService;
    private final PushRegistrationService pushRegistrationService;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(Long userId) {
        List<Long> affectedUserIds = familyService.deactivateForWithdrawal(userId);
        socialAccountService.retireForUsers(affectedUserIds);
        pushRegistrationService.revokeForUsers(affectedUserIds);
    }
}
