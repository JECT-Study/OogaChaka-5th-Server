package com.ject.oogachaka.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.auth.service.SocialAccountService;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.notification.service.PushRegistrationService;
import com.ject.oogachaka.user.config.AccountWithdrawalProperties;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 실제 설정 바인딩과 실행 판정 순서를 확인한다. DB·Redis 불변은 목 호출만으로 주장하지 않는다. */
class AccountWithdrawalAvailabilityTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(UserWithdrawalService.class)
        .withBean(UserService.class, () -> mock(UserService.class))
        .withBean(FamilyService.class, () -> mock(FamilyService.class))
        .withBean(SocialAccountService.class, () -> mock(SocialAccountService.class))
        .withBean(PushRegistrationService.class, () -> mock(PushRegistrationService.class));

    // 설정 누락과 명시적 false 모두 자격 확인을 거친 부모·미소속 사용자를 첫 변경 전에 503으로 거절한다.
    @ParameterizedTest
    @ValueSource(strings = {"", "false"})
    void 비활성_설정은_자격_검사_뒤_변경을_시작하지_않는다(String value) {
        var configured = value.isEmpty() ? context : context.withPropertyValues("app.account-withdrawal.enabled=" + value);
        configured.run(beans -> {
            assertThat(beans.getBean(AccountWithdrawalProperties.class).enabled()).isFalse();
            var users = beans.getBean(UserService.class);
            var families = beans.getBean(FamilyService.class);
            var order = inOrder(users, families);
            for (Optional<FamilyRole> role : List.of(Optional.of(FamilyRole.PARENT), Optional.<FamilyRole>empty())) {
                when(families.findFamilyRole(7L)).thenReturn(role);
                assertError(beans.getBean(UserWithdrawalService.class), ErrorCode.ACCOUNT_WITHDRAWAL_UNAVAILABLE);
                order.verify(users).requireAvailable(7L);
                order.verify(families).findFamilyRole(7L);
            }
            verify(families, never()).deactivateForWithdrawal(anyLong());
            verifyNoInteractions(beans.getBean(SocialAccountService.class), beans.getBean(PushRegistrationService.class));
        });
    }

    // 기능이 꺼져도 중지 사용자 401과 자녀 403을 먼저 반환하여 503으로 권한 응답을 가리지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {"INACTIVE", "CHILD"})
    void 비활성_중에도_기존_자격과_권한_오류를_유지한다(String type) {
        context.withPropertyValues("app.account-withdrawal.enabled=false").run(beans -> {
            var users = beans.getBean(UserService.class);
            var families = beans.getBean(FamilyService.class);
            ErrorCode expected;
            if (type.equals("INACTIVE")) {
                doThrow(new BusinessException(ErrorCode.AUTH_TOKEN_INVALID)).when(users).requireAvailable(7L);
                expected = ErrorCode.AUTH_TOKEN_INVALID;
            } else {
                when(families.findFamilyRole(7L)).thenReturn(Optional.of(FamilyRole.CHILD));
                expected = ErrorCode.FORBIDDEN;
            }
            assertError(beans.getBean(UserWithdrawalService.class), expected);
            verify(families, never()).deactivateForWithdrawal(anyLong());
            verifyNoInteractions(beans.getBean(SocialAccountService.class), beans.getBean(PushRegistrationService.class));
        });
    }

    // 명시적 true에서만 기존 가족 중지·소셜 종료·푸시 해제 순서로 처리를 위임한다.
    @Test
    void 명시적으로_켠_설정만_기존_탈퇴를_실행한다() {
        context.withPropertyValues("app.account-withdrawal.enabled=true").run(beans -> {
            assertThat(beans.getBean(AccountWithdrawalProperties.class).enabled()).isTrue();
            var families = beans.getBean(FamilyService.class);
            var accounts = beans.getBean(SocialAccountService.class);
            var registrations = beans.getBean(PushRegistrationService.class);
            var affected = List.of(7L, 8L);
            when(families.deactivateForWithdrawal(7L)).thenReturn(affected);
            beans.getBean(UserWithdrawalService.class).withdraw(7L);
            var order = inOrder(families, accounts, registrations);
            order.verify(families).deactivateForWithdrawal(7L);
            order.verify(accounts).retireForUsers(affected);
            order.verify(registrations).revokeForUsers(affected);
        });
    }

    private void assertError(UserWithdrawalService service, ErrorCode code) {
        assertThatThrownBy(() -> service.withdraw(7L)).isInstanceOfSatisfying(BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(code));
    }
}
