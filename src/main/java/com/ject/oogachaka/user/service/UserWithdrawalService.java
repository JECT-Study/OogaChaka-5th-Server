package com.ject.oogachaka.user.service;

import com.ject.oogachaka.auth.service.SocialAccountService;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.notification.service.PushRegistrationService;
import com.ject.oogachaka.user.config.AccountWithdrawalProperties;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 이용 중지·소셜 연결 종료·푸시 등록 삭제를 하나의 DB 트랜잭션으로 묶는다. 외부 호출은 하지 않는다. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(AccountWithdrawalProperties.class)
@Transactional(readOnly = true)
public class UserWithdrawalService {

    private final FamilyService familyService;
    private final SocialAccountService socialAccountService;
    private final PushRegistrationService pushRegistrationService;
    private final UserService userService;
    private final AccountWithdrawalProperties withdrawalProperties;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(Long userId) {
        if (!withdrawalProperties.enabled()) {
            // 기능 중지는 기존 401·403을 가리지 않는다. 이 경로는 첫 쓰기와 Redis 호출 전에 끝난다.
            userService.requireAvailable(userId);
            if (familyService.findFamilyRole(userId).filter(role -> role != FamilyRole.PARENT).isPresent()) {
                throw new BusinessException(ErrorCode.FORBIDDEN);
            }
            throw new BusinessException(ErrorCode.ACCOUNT_WITHDRAWAL_UNAVAILABLE);
        }
        List<Long> affectedUserIds = familyService.deactivateForWithdrawal(userId);
        socialAccountService.retireForUsers(affectedUserIds);
        pushRegistrationService.revokeForUsers(affectedUserIds);
    }
}
