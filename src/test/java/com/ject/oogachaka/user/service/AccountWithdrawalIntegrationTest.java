package com.ject.oogachaka.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.auth.entity.SocialAccount;
import com.ject.oogachaka.auth.enums.AuthProvider;
import com.ject.oogachaka.auth.repository.AuthTokenStore;
import com.ject.oogachaka.auth.repository.SocialAccountRepository;
import com.ject.oogachaka.auth.service.SocialAccountService;
import com.ject.oogachaka.auth.service.TokenService;
import com.ject.oogachaka.auth.token.JwtTokenProvider;
import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.enums.GrowthStage;
import com.ject.oogachaka.family.dto.ChildProfileUpdateRequest;
import com.ject.oogachaka.family.dto.FamilyCreateRequest;
import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.InviteCodeStore;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.config.JwtProperties;
import com.ject.oogachaka.global.crypto.HmacService;
import com.ject.oogachaka.global.crypto.TestCryptoKeys;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.notification.dto.PushRegistrationRequest;
import com.ject.oogachaka.notification.entity.DeviceToken;
import com.ject.oogachaka.notification.enums.DevicePlatform;
import com.ject.oogachaka.notification.repository.DeviceTokenRepository;
import com.ject.oogachaka.notification.service.PushRegistrationService;
import com.ject.oogachaka.point.entity.PointHist;
import com.ject.oogachaka.point.enums.PointReason;
import com.ject.oogachaka.point.enums.PointReferenceType;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import com.ject.oogachaka.user.entity.User;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.TransactionDefinition;

/**
 * 실제 격리 MySQL·Flyway·JPA로 이용 중지/기록 보존/경합/롤백을 검증한다.
 * Redis refresh·초대와 HMAC은 목 객체이며 실제 Redis 원자성·OAuth·FCM을 검증하지 않는다.
 */
@Import({UserWithdrawalService.class, UserProfileService.class, SocialAccountService.class,
    PushRegistrationService.class, TokenService.class, AccountWithdrawalIntegrationTest.TokenConfig.class})
@TestPropertySource(properties = "app.account-withdrawal.enabled=true")
class AccountWithdrawalIntegrationTest extends MySqlIntegrationTest {
    @Autowired private UserWithdrawalService withdrawal;
    @Autowired private UserProfileService profiles;
    @MockitoSpyBean private UserService users;
    @MockitoSpyBean private FamilyService families;
    @Autowired private SocialAccountService accounts;
    @Autowired private SocialAccountRepository socialAccounts;
    @Autowired private DeviceTokenRepository devices;
    @Autowired private TokenService tokens;
    @Autowired private EntityManager entityManager;
    @MockitoBean private AuthTokenStore tokenStore;
    @MockitoBean private HmacService hmac;
    @Autowired private InviteCodeStore invites;
    @MockitoSpyBean private PushRegistrationService registrations;
    @MockitoSpyBean private ImageService images;

    // 두 부모 중 한 명 탈퇴는 그 부모의 로그인 연결·모든 기기만 무효화하고 다른 구성원·재입장을 유지한다.
    @Test
    void 다른_부모가_남으면_가족과_자녀의_이용을_유지한다() {
        Household h = household(true);
        withdrawal.withdraw(h.parent());

        assertThat(user(h.parent()).isAvailable()).isFalse();
        assertThat(user(h.otherParent()).isAvailable()).isTrue();
        assertThat(user(h.child()).isAvailable()).isTrue();
        assertThat(familyRepository.findById(h.family()).orElseThrow().isAvailable()).isTrue();
        assertThat(devices.findAllByUserIdIn(List.of(h.parent()))).isEmpty();
        assertThat(devices.findAllByUserIdIn(List.of(h.otherParent(), h.child(), h.sibling()))).hasSize(6);
        assertThat(socialAccounts.findByAuthProviderAndProviderUserIdHash(AuthProvider.GOOGLE, hash(h.parent()))).isEmpty();
        assertThat(sql().queryForObject("select count(*) from social_account where user_id = ? and retired_at is not null", Long.class, h.parent())).isEqualTo(1L);
        assertThat(families.getMyFamily(h.otherParent()).members()).extracting(member -> member.userId())
            .containsExactly(h.otherParent(), h.child(), h.sibling());
        when(invites.consume("ABC234")).thenReturn(Optional.of(h.family()));
        assertThat(families.joinAsChild("ABC234").userId()).isEqualTo(h.child());
        assertRecords(h);
    }

    // 마지막 부모 탈퇴 직후 두 기기의 기존 refresh와 자녀 인증·재입장·재발급을 모두 거부하며 기록은 남긴다.
    @Test
    void 마지막_부모가_탈퇴하면_전원_중지하고_기존_기기를_차단한다() {
        Household h = household(false);
        String photo = newTransaction().execute(status -> {
            String id = images.store(h.parent(), png());
            users.lockUser(h.child()).updateProfileImage(id);
            return id;
        });
        var first = tokens.issue(h.parent());
        var second = tokens.issue(h.parent());
        var child = tokens.issue(h.child());
        withdrawal.withdraw(h.parent());
        withdrawal.withdraw(h.parent());

        assertThat(h.allIds()).allSatisfy(id -> {
            assertThat(user(id).isAvailable()).isFalse();
            assertError(() -> users.requireAvailable(id), ErrorCode.AUTH_TOKEN_INVALID);
        });
        assertThat(familyRepository.findById(h.family()).orElseThrow().isAvailable()).isFalse();
        assertThat(devices.findAllByUserIdIn(h.allIds())).isEmpty();
        assertThat(user(h.child()).getProfileImageId()).isEqualTo(photo);
        assertThat(sql().queryForObject("select count(*) from image_content where id = ?", Long.class, photo)).isEqualTo(1L);
        assertThat(users.listPushEnabledUserIds(h.allIds())).isEmpty();
        assertError(() -> tokens.refresh(first.refreshToken()), ErrorCode.AUTH_TOKEN_INVALID);
        assertError(() -> tokens.refresh(second.refreshToken()), ErrorCode.AUTH_TOKEN_INVALID);
        assertError(() -> tokens.refresh(child.refreshToken()), ErrorCode.AUTH_TOKEN_INVALID);
        assertError(() -> families.reissueInviteCode(h.parent()), ErrorCode.AUTH_TOKEN_INVALID);
        assertError(() -> families.getMyFamily(h.child()), ErrorCode.AUTH_TOKEN_INVALID);
        assertError(() -> profiles.updateChildProfile(h.parent(), h.child(), request("금지", null), null), ErrorCode.AUTH_TOKEN_INVALID);
        when(invites.consume("ABC234")).thenReturn(Optional.of(h.family()));
        assertError(() -> families.joinAsChild("ABC234"), ErrorCode.FAMILY_INVITE_CODE_NOT_FOUND);
        assertRecords(h);
    }

    // 입장·코드 발급·갱신이 먼저 성공해도 이후 탈퇴가 새 세션을 차단하고 그전에 저장한 프로필·기록은 보존한다.
    @Test
    void 선행한_이용_요청도_탈퇴_커밋_후에는_세션을_복원하지_못한다() {
        Household h = household(false);
        when(invites.issue(h.family())).thenReturn(new InviteCodeStore.InviteCode("ABC234", OffsetDateTime.now().plusHours(48)));
        families.reissueInviteCode(h.parent());
        when(invites.consume("ABC234")).thenReturn(Optional.of(h.family()));
        families.joinAsChild("ABC234");
        profiles.updateChildProfile(h.parent(), h.child(), request("탈퇴전이름", "https://example.com/new.png"), null);
        when(tokenStore.rotate(any(), any())).thenReturn(true);
        var renewed = tokens.refresh(tokens.issue(h.child()).refreshToken());
        withdrawal.withdraw(h.parent());

        assertError(() -> tokens.refresh(renewed.refreshToken()), ErrorCode.AUTH_TOKEN_INVALID);
        assertThat(user(h.child()).getNickname()).isEqualTo("탈퇴전이름");
        assertThat(user(h.child()).getProfileImageUrl()).isEqualTo("https://example.com/new.png");
        assertRecords(h);
    }

    // 같은 소셜 ID로 재가입해도 새 사용자·새 로그인 연결을 만들며 이전 구성원·잔액·기록을 승계하지 않는다.
    @Test
    void 재가입은_새_계정으로_시작하고_이전_기록을_연결하지_않는다() {
        Household h = household(false);
        withdrawal.withdraw(h.parent());
        var result = accounts.findOrCreate(AuthProvider.GOOGLE, hash(h.parent()), "다시가입", "test@example.invalid");
        var repeated = accounts.findOrCreate(AuthProvider.GOOGLE, hash(h.parent()), "무시", null);

        assertThat(result.isNewUser()).isTrue();
        assertThat(result.userId()).isNotEqualTo(h.parent());
        assertThat(repeated.userId()).isEqualTo(result.userId());
        assertThat(repeated.isNewUser()).isFalse();
        assertThat(familyMemberRepository.findByUserId(result.userId())).isEmpty();
        assertThat(user(result.userId()).getPoint()).isZero();
        assertThat(user(result.userId()).isAvailable()).isTrue();
        assertThat(sql().queryForObject("select count(*) from social_account where auth_provider = 'GOOGLE' and provider_user_id_hash = ?", Long.class, hash(h.parent()))).isEqualTo(2L);
        assertRecords(h);
    }

    // 같은 가족의 두 부모가 동시에 탈퇴해도 최종 상태는 전원 중지이고 한 번의 재시도로 되살아나지 않는다.
    @Test
    void 두_보호자_동시_탈퇴에서_마지막_판정을_직렬화한다() throws Exception {
        Household h = household(true);
        concurrently(() -> { withdrawal.withdraw(h.parent()); return null; },
            () -> { withdrawal.withdraw(h.otherParent()); return null; });
        assertThat(h.allIds()).allSatisfy(id -> assertThat(user(id).isAvailable()).isFalse());
        assertThat(familyRepository.findById(h.family()).orElseThrow().isAvailable()).isFalse();
        assertThat(devices.findAllByUserIdIn(h.allIds())).isEmpty();
        assertRecords(h);
    }

    // 같은 부모의 중복·동시 탈퇴는 남은 부모와 자녀를 잘못 중지하지 않는다.
    @Test
    void 중복_탈퇴가_남은_보호자를_제거하지_않는다() throws Exception {
        Household h = household(true);
        concurrently(() -> { withdrawal.withdraw(h.parent()); return null; },
            () -> { withdrawal.withdraw(h.parent()); return null; });
        assertThat(user(h.otherParent()).isAvailable()).isTrue();
        assertThat(user(h.child()).isAvailable()).isTrue();
        assertThat(familyRepository.findById(h.family()).orElseThrow().isAvailable()).isTrue();
        assertRecords(h);
    }

    // 푸시 등록 삭제까지 수행한 뒤 실패하면 사용자·가족·소셜 연결·모든 기기 등록이 함께 복구된다.
    @Test
    void 탈퇴_도중_실패는_전체_DB_변경을_롤백한다() {
        Household h = household(false);
        AtomicBoolean failureReached = new AtomicBoolean();
        PushRegistrationService target = AopTestUtils.getUltimateTargetObject(registrations);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            entityManager.flush();
            failureReached.set(true);
            throw new IllegalStateException("테스트용 탈퇴 저장 실패");
        }).when(target).revokeForUsers(any());

        assertThatThrownBy(() -> withdrawal.withdraw(h.parent())).isInstanceOf(IllegalStateException.class)
            .hasMessage("테스트용 탈퇴 저장 실패");
        assertThat(failureReached).isTrue();
        assertThat(h.allIds()).allSatisfy(id -> assertThat(user(id).isAvailable()).isTrue());
        assertThat(familyRepository.findById(h.family()).orElseThrow().isAvailable()).isTrue();
        assertThat(socialAccounts.findByAuthProviderAndProviderUserIdHash(AuthProvider.GOOGLE, hash(h.parent()))).isPresent();
        assertThat(devices.findAllByUserIdIn(h.allIds())).hasSize(6);
        assertRecords(h);
    }

    // 재발급·갱신·등록·수정은 잠금 호출 진입과 커밋 전 미완료를 확인한다. 직접 저장소를 잠그는 JOIN은 종료 뒤 거절만 확인한다.
    @ParameterizedTest
    @EnumSource(RevocationRace.class)
    void 탈퇴와_입장_재발급_갱신_등록_수정의_경합에서_권한을_복원하지_않는다(RevocationRace race) throws Exception {
        Household h = household(false);
        Callable<?> contender;
        ErrorCode expected = ErrorCode.AUTH_TOKEN_INVALID;
        switch (race) {
            case JOIN -> {
                when(invites.consume("ABC234")).thenReturn(Optional.of(h.family()));
                contender = () -> families.joinAsChild("ABC234");
                expected = ErrorCode.FAMILY_INVITE_CODE_NOT_FOUND;
            }
            case REISSUE -> contender = () -> families.reissueInviteCode(h.parent());
            case REFRESH -> {
                String refresh = tokens.issue(h.parent()).refreshToken();
                when(tokenStore.rotate(any(), any())).thenReturn(true);
                var renewed = tokens.refresh(refresh);
                assertThat(renewed.refreshToken()).isNotEqualTo(refresh);
                // 정상 갱신이 가능한 전제는 유지하고, 이후 자격 차단이 저장소까지 도달하지 않는지 구분한다.
                clearInvocations(tokenStore);
                contender = () -> tokens.refresh(renewed.refreshToken());
            }
            case REGISTER -> contender = () -> {
                registrations.register(h.parent(), new PushRegistrationRequest("TEST_ONLY_DEVICE", DevicePlatform.IOS));
                return null;
            };
            case PROFILE -> contender = () -> profiles.updateChildProfile(h.parent(), h.child(), request("금지", null), null);
            default -> throw new AssertionError(race);
        }
        assertAfterWithdrawal(h, contender, expected, race);
        if (race == RevocationRace.REFRESH) verifyNoInteractions(tokenStore);
        assertThat(devices.findAllByUserIdIn(h.allIds())).isEmpty();
        assertThat(user(h.child()).getNickname()).isEqualTo("자녀");
        assertRecords(h);
    }

    // 최초 소셜 가입이 겹쳐도 활성 연결·사용자는 하나이고 패자는 409 또는 같은 가입 결과를 받는다.
    @Test
    void 소셜_동시_가입에서_중복_계정과_고아_사용자를_만들지_않는다() throws Exception {
        Long marker = newTransaction().execute(status -> userRepository.save(User.create("식별기준")).getId());
        String identity = hash(marker + 1000000), nickname = "동시가입" + marker;
        var results = new java.util.concurrent.ConcurrentLinkedQueue<Long>();
        Callable<?> signup = () -> {
            try { results.add(accounts.findOrCreate(AuthProvider.GOOGLE, identity, nickname, null).userId()); }
            catch (BusinessException e) { assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_USER); }
            return null;
        };
        concurrently(signup, signup);
        Long id = socialAccounts.findByAuthProviderAndProviderUserIdHash(AuthProvider.GOOGLE, identity).orElseThrow().getUserId();
        assertThat(results).isNotEmpty().allMatch(id::equals);
        assertThat(sql().queryForObject("select count(*) from users where nickname = ?", Long.class, nickname)).isEqualTo(1L);
    }

    // 기존 소셜 연결을 읽은 로그인은 사용자 잠금에서 기다린 뒤 409이며, 커밋 뒤 재시도만 새 계정으로 가입한다.
    @Test
    void 탈퇴_중_소셜_로그인은_이전_사용자를_되살리지_않는다() throws Exception {
        Household h = household(false);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch stopped = new CountDownLatch(1), release = new CountDownLatch(1), reachedLock = new CountDownLatch(1);
        try {
            Future<?> first = pool.submit(() -> {
                var tx = newTransaction();
                tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                tx.executeWithoutResult(status -> {
                    withdrawal.withdraw(h.parent()); stopped.countDown(); await(release);
                });
            });
            assertThat(stopped.await(10, TimeUnit.SECONDS)).isTrue();
            observeUserLock(h.parent(), reachedLock);
            Future<?> second = pool.submit(() -> assertError(
                () -> accounts.findOrCreate(AuthProvider.GOOGLE, hash(h.parent()), "재가입", null), ErrorCode.CONFLICT));
            assertWaitingAtLock(second, reachedLock);
            release.countDown(); first.get(10, TimeUnit.SECONDS); second.get(10, TimeUnit.SECONDS);
            var account = accounts.findOrCreate(AuthProvider.GOOGLE, hash(h.parent()), "재가입", null);
            assertThat(account.userId()).isNotEqualTo(h.parent());
            assertThat(familyMemberRepository.findByUserId(account.userId())).isEmpty();
            assertRecords(h);
        } finally {
            release.countDown(); pool.shutdownNow(); pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    // 닉네임·사진을 서로 다른 요청으로 동시에 수정하면 가족 재조회에 두 결과가 모두 남고 형제·보상은 불변이다.
    @Test
    void 서로_다른_필드의_동시_수정을_모두_보존한다() throws Exception {
        Household h = household(true);
        concurrently(() -> profiles.updateChildProfile(h.parent(), h.child(), request("새닉네임", null), null),
            () -> profiles.updateChildProfile(h.otherParent(), h.child(), request(null, "https://example.com/new.png"), null));

        var child = families.getMyFamily(h.parent()).members().stream().filter(member -> member.userId().equals(h.child())).findFirst().orElseThrow();
        assertThat(child.nickname()).isEqualTo("새닉네임");
        assertThat(child.profileImageUrl()).isEqualTo("https://example.com/new.png");
        assertThat(child.familyRole()).isEqualTo(FamilyRole.CHILD);
        assertThat(user(h.sibling()).getNickname()).isEqualTo("형제");
        assertThat(user(h.sibling()).getProfileImageUrl()).isEqualTo("https://example.com/sibling.png");
        assertRecords(h);
    }

    // 같은 가족 부모라도 부모 계정 대상, 다른 가족 자녀, 자녀 요청자와 중지된 대상 자녀의 수정은 차단한다.
    @Test
    void 자녀_수정의_가족_계정유형_이용자격을_확인한다() {
        Household h = household(true), other = household(false);
        assertError(() -> profiles.updateChildProfile(h.parent(), h.otherParent(), request("금지", null), null), ErrorCode.FORBIDDEN);
        assertError(() -> profiles.updateChildProfile(h.parent(), other.child(), request("금지", null), null), ErrorCode.FORBIDDEN);
        assertError(() -> profiles.updateChildProfile(h.child(), h.sibling(), request("금지", null), null), ErrorCode.FORBIDDEN);
        newTransaction().executeWithoutResult(status -> users.lockUser(h.sibling()).deactivate(LocalDateTime.now()));
        assertError(() -> profiles.updateChildProfile(h.parent(), h.sibling(), request("금지", null), null), ErrorCode.FORBIDDEN);
        assertThat(user(h.child()).getNickname()).isEqualTo("자녀");
        assertThat(user(other.child()).getNickname()).isEqualTo("자녀");
        assertRecords(h);
    }

    // 새 사진 저장·프로필 flush·이전 사진 삭제 뒤 실패해도 두 값과 이전 사진 본문이 함께 복구된다.
    @Test
    void 사진_교체_도중_실패는_닉네임과_사진을_함께_보존한다() throws IOException {
        Household h = household(false);
        String previous = newTransaction().execute(status -> {
            String id = images.store(h.parent(), png());
            users.lockUser(h.child()).updateProfileImage(id);
            return id;
        });
        AtomicBoolean failureReached = new AtomicBoolean();
        ImageService target = AopTestUtils.getUltimateTargetObject(images);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            failureReached.set(true);
            throw new IllegalStateException("테스트용 사진 교체 실패");
        }).when(target).deleteIfUnlinked(previous);

        assertThatThrownBy(() -> profiles.updateChildProfile(h.parent(), h.child(), request("취소할이름", null), png()))
            .isInstanceOf(IllegalStateException.class).hasMessage("테스트용 사진 교체 실패");
        assertThat(failureReached).isTrue();
        var child = families.getMyFamily(h.parent()).members().stream().filter(member -> member.userId().equals(h.child())).findFirst().orElseThrow();
        assertThat(child.nickname()).isEqualTo("자녀");
        assertThat(user(h.child()).getProfileImageId()).isEqualTo(previous);
        assertThat(images.getImage(h.parent(), previous).content()).isNotEmpty();
        assertThat(sql().queryForObject("select count(*) from image_file where owner_user_id = ?", Long.class, h.parent())).isEqualTo(1L);
        assertRecords(h);
    }

    // 가족 생성이 탈퇴보다 먼저 확정돼도 같은 사용자 잠금 뒤 판정을 다시 하여 남는 이용 가능 가족을 만들지 않는다.
    @Test
    void 미소속_사용자의_가족_생성과_탈퇴_경합을_처리한다() throws Exception {
        Long parent = newTransaction().execute(status -> userRepository.save(User.create("미소속")).getId());
        when(invites.issue(any())).thenReturn(new InviteCodeStore.InviteCode("ABC234", OffsetDateTime.now().plusHours(48)));
        concurrently(() -> {
            try { families.createFamily(parent, new FamilyCreateRequest("새자녀", null)); }
            catch (BusinessException e) { assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AUTH_TOKEN_INVALID); }
            return null;
        }, () -> {
            try { withdrawal.withdraw(parent); }
            catch (BusinessException e) {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
                withdrawal.withdraw(parent);
            }
            return null;
        });
        assertThat(user(parent).isAvailable()).isFalse();
        familyMemberRepository.findByUserId(parent).ifPresent(member -> {
            assertThat(familyRepository.findById(member.getFamilyId()).orElseThrow().isAvailable()).isFalse();
            familyMemberRepository.findAllByFamilyIdOrderByIdAsc(member.getFamilyId()).forEach(m -> assertThat(user(m.getUserId()).isAvailable()).isFalse());
        });
    }

    // 자격 조회를 통과한 재발급도 가족 종료가 먼저 커밋되면 최신 사용자 자격으로 401을 반환한다.
    @Test
    void 재발급_자격_조회_뒤_가족이_종료되면_인증_취소로_응답한다() throws Exception {
        assertClosureAfterAuthorization(false, false);
    }

    // 자격 조회를 통과한 자녀 변경도 가족 종료가 먼저 커밋되면 두 값을 보존하고 401을 반환한다.
    @Test
    void 프로필_자격_조회_뒤_가족이_종료되면_인증_취소로_응답한다() throws Exception {
        assertClosureAfterAuthorization(true, false);
    }

    // 재발급이 가족 잠금 호출에 도달해 미완료인 동안 종료를 커밋하면 기다린 요청을 401로 차단한다.
    @Test
    void 가족_잠금에서_대기한_재발급은_종료_뒤_차단된다() throws Exception {
        assertClosureAfterAuthorization(false, true);
    }

    // 자녀 변경이 가족 잠금 호출에 도달해 미완료인 동안 종료를 커밋하면 프로필을 바꾸지 않는다.
    @Test
    void 가족_잠금에서_대기한_프로필_변경은_종료_뒤_차단된다() throws Exception {
        assertClosureAfterAuthorization(true, true);
    }

    // 같은 기기를 다른 계정이 먼저 등록한 뒤 이전 계정이 탈퇴해도 현재 소유자의 등록은 유지한다.
    @Test
    void 기기_소유자_전환_뒤_이전_계정의_탈퇴는_새_등록을_보존한다() {
        Household old = household(false), current = household(false);
        DeviceToken device = devices.findAllByUserIdIn(List.of(old.parent())).get(0);
        when(hmac.hash(device.getToken(), com.ject.oogachaka.global.crypto.HmacPurpose.DEVICE_TOKEN)).thenReturn(device.getTokenHash());
        registrations.register(current.parent(), new PushRegistrationRequest(device.getToken(), DevicePlatform.ANDROID));
        withdrawal.withdraw(old.parent());

        DeviceToken retained = devices.findByTokenHash(device.getTokenHash()).orElseThrow();
        assertThat(retained.getUserId()).isEqualTo(current.parent());
        assertThat(retained.getDevicePlatform()).isEqualTo(DevicePlatform.ANDROID);
        assertThat(user(current.parent()).isAvailable()).isTrue();
        assertRecords(old);
        assertRecords(current);
    }

    // 정상 닉네임과 깨진 PNG를 함께 보내면 실제 이미지 검증이 거부하고 두 값·형제·보상을 보존한다.
    @Test
    void 깨진_사진과_함께_보낸_닉네임도_저장하지_않는다() {
        Household h = household(false);
        var invalid = new MockMultipartFile("file", "broken.png", "image/png", new byte[]{1});
        assertError(() -> profiles.updateChildProfile(h.parent(), h.child(), request("변경금지", null), invalid), ErrorCode.INVALID_REQUEST);
        var child = families.getMyFamily(h.parent()).members().stream().filter(member -> member.userId().equals(h.child())).findFirst().orElseThrow();
        assertThat(child.nickname()).isEqualTo("자녀");
        assertThat(child.profileImageUrl()).isEqualTo("https://example.com/old.png");
        assertThat(user(h.sibling()).getNickname()).isEqualTo("형제");
        assertRecords(h);
    }

    private void assertClosureAfterAuthorization(boolean profile, boolean waitForLock) throws Exception {
        Household h = household(false);
        CountDownLatch stopped = new CountDownLatch(1), reachedLock = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1), enterLock = new CountDownLatch(1);
        FamilyService target = AopTestUtils.getUltimateTargetObject(families);
        doAnswer(invocation -> {
            reachedLock.countDown();
            if (!waitForLock) await(enterLock);
            return invocation.callRealMethod();
        }).when(target).lockFamily(h.family());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> {
                var tx = newTransaction();
                tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                tx.executeWithoutResult(status -> {withdrawal.withdraw(h.parent());stopped.countDown();await(release);});
            });
            assertThat(stopped.await(10, TimeUnit.SECONDS)).isTrue();
            Future<ErrorCode> second = pool.submit(() -> {
                try {
                    if (profile) profiles.updateChildProfile(h.parent(), h.child(), request("금지", null), null);
                    else families.reissueInviteCode(h.parent());
                    throw new AssertionError("중지된 계정의 요청이 성공했습니다.");
                } catch (BusinessException error) {return error.getErrorCode();}
            });
            assertThat(reachedLock.await(10, TimeUnit.SECONDS)).as("자격 조회 뒤 가족 잠금 호출 도달").isTrue();
            if (waitForLock) {
                assertThatThrownBy(() -> second.get(200, TimeUnit.MILLISECONDS))
                    .as("가족 잠금을 보유한 동안 경쟁 요청은 완료되지 않음")
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            }
            release.countDown();first.get(10, TimeUnit.SECONDS);enterLock.countDown();
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(ErrorCode.AUTH_TOKEN_INVALID);
            assertThat(familyRepository.findById(h.family()).orElseThrow().isAvailable()).isFalse();
            assertThat(user(h.child()).getNickname()).isEqualTo("자녀");
            assertThat(user(h.child()).getProfileImageUrl()).isEqualTo("https://example.com/old.png");
            assertRecords(h);
        } finally {
            release.countDown();enterLock.countDown();pool.shutdownNow();pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private Household household(boolean twoParents) {
        return newTransaction().execute(status -> {
            User parent = userRepository.save(User.create("부모"));
            User second = twoParents ? userRepository.save(User.create("다른부모")) : null;
            User child = User.createChild("자녀", "https://example.com/old.png");
            child.changePoint(765);
            child = userRepository.save(child);
            User sibling = userRepository.save(User.createChild("형제", "https://example.com/sibling.png"));
            Family family = familyRepository.save(Family.create());
            familyMemberRepository.save(FamilyMember.create(family.getId(), parent.getId(), FamilyRole.PARENT));
            if (second != null) familyMemberRepository.save(FamilyMember.create(family.getId(), second.getId(), FamilyRole.PARENT));
            familyMemberRepository.save(FamilyMember.create(family.getId(), child.getId(), FamilyRole.CHILD));
            familyMemberRepository.save(FamilyMember.create(family.getId(), sibling.getId(), FamilyRole.CHILD));
            socialAccounts.save(SocialAccount.create(parent.getId(), AuthProvider.GOOGLE, hash(parent.getId()), "test@example.invalid"));
            Character character = Character.create(child.getId(), "보존캐릭터");
            character.applyGrowth(27, GrowthStage.EGG, null);
            entityManager.persist(character);
            entityManager.persist(PointHist.create(child.getId(), 765, PointReason.TASK_REWARD, PointReferenceType.TASK, 123L, 765));
            Household h = new Household(family.getId(), parent.getId(), second == null ? null : second.getId(), child.getId(), sibling.getId());
            for (Long id : h.allIds()) {
                for (int device = 0; device < 2; device++) {
                    devices.save(DeviceToken.create(id, "TEST_ONLY_DEVICE_" + id + "_" + device, hash(id * 10 + device), DevicePlatform.IOS));
                }
            }
            return h;
        });
    }

    private void assertRecords(Household h) {
        assertThat(user(h.child()).getPoint()).isEqualTo(765);
        assertThat(familyMemberRepository.findAllByFamilyIdOrderByIdAsc(h.family())).hasSize(h.allIds().size());
        assertThat(familyMemberRepository.findByUserId(h.parent()).orElseThrow().getFamilyRole()).isEqualTo(FamilyRole.PARENT);
        assertThat(familyMemberRepository.findByUserId(h.child()).orElseThrow().getFamilyRole()).isEqualTo(FamilyRole.CHILD);
        assertThat(sql().queryForObject("select exp from characters where user_id = ?", Integer.class, h.child())).isEqualTo(27);
        assertThat(sql().queryForObject("select count(*) from point_hist where user_id = ? and amount = 765 and after_point = 765", Long.class, h.child())).isEqualTo(1L);
    }

    private void assertAfterWithdrawal(Household h, Callable<?> contender, ErrorCode error, RevocationRace race) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch stopped = new CountDownLatch(1), release = new CountDownLatch(1), started = new CountDownLatch(1);
        CountDownLatch reachedLock = new CountDownLatch(1);
        try {
            Future<?> first = pool.submit(() -> {
                var tx = newTransaction();tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                tx.executeWithoutResult(status -> {withdrawal.withdraw(h.parent());stopped.countDown();await(release);});
            });
            assertThat(stopped.await(10, TimeUnit.SECONDS)).isTrue();
            // 탈퇴가 이미 잠근 뒤 설치하여 경쟁 요청의 실제 호출만 관측한다. 잠금의 실 구현은 대체하지 않는다.
            switch (race) {
                case REISSUE, PROFILE -> observeFamilyLock(h.family(), reachedLock);
                case REFRESH, REGISTER -> observeAvailableUserLock(h.parent(), reachedLock);
                case JOIN -> { /* 저장소 직접 잠금 경로에는 서비스 스파이 신호를 잠금 도달 근거로 쓰지 않는다. */ }
            }
            Future<?> second = pool.submit(() -> {
                started.countDown();
                assertError(() -> { try { contender.call(); } catch (RuntimeException e) { throw e; } catch (Exception e) { throw new IllegalStateException(e); } }, error);
            });
            if (race == RevocationRace.JOIN) {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            } else {
                assertWaitingAtLock(second, reachedLock);
            }
            release.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private void observeFamilyLock(Long familyId, CountDownLatch reachedLock) {
        FamilyService target = AopTestUtils.getUltimateTargetObject(families);
        doAnswer(invocation -> {
            reachedLock.countDown();
            return invocation.callRealMethod();
        }).when(target).lockFamily(familyId);
    }

    private void observeAvailableUserLock(Long userId, CountDownLatch reachedLock) {
        UserService target = AopTestUtils.getUltimateTargetObject(users);
        doAnswer(invocation -> {
            reachedLock.countDown();
            return invocation.callRealMethod();
        }).when(target).lockAvailableUser(userId);
    }

    private void observeUserLock(Long userId, CountDownLatch reachedLock) {
        UserService target = AopTestUtils.getUltimateTargetObject(users);
        doAnswer(invocation -> {
            reachedLock.countDown();
            return invocation.callRealMethod();
        }).when(target).lockUser(userId);
    }

    private void assertWaitingAtLock(Future<?> contender, CountDownLatch reachedLock) throws Exception {
        assertThat(reachedLock.await(10, TimeUnit.SECONDS)).as("경쟁 요청의 실제 잠금 메서드 진입").isTrue();
        assertThatThrownBy(() -> contender.get(200, TimeUnit.MILLISECONDS))
            .as("잠금 호출에 진입한 경쟁 요청은 탈퇴 커밋 전 완료되지 않음")
            .isInstanceOf(java.util.concurrent.TimeoutException.class);
    }

    private void concurrently(Callable<?> first, Callable<?> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> a = pool.submit(() -> { await(start); return first.call(); });
            Future<?> b = pool.submit(() -> { await(start); return second.call(); });
            start.countDown();
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("경합 테스트 신호 시간 초과");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void assertError(Runnable action, ErrorCode error) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(error));
    }

    private User user(Long id) { return userRepository.findById(id).orElseThrow(); }
    private JdbcTemplate sql() { return new JdbcTemplate(dataSource); }
    private static String hash(Long id) { return "%064x".formatted(id); }
    private ChildProfileUpdateRequest request(String nickname, String photo) {
        var request = new ChildProfileUpdateRequest();
        if (nickname != null) request.setNickname(nickname);
        if (photo != null) request.setProfileImageUrl(photo);
        return request;
    }
    private MockMultipartFile png() {
        try (var input = getClass().getResourceAsStream("/images/small.png")) {
            if (input == null) throw new IllegalStateException("테스트 이미지 없음");
            return new MockMultipartFile("file", "child.png", "image/png", input.readAllBytes());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
    private enum RevocationRace { JOIN, REISSUE, REFRESH, REGISTER, PROFILE }

    private record Household(Long family, Long parent, Long otherParent, Long child, Long sibling) {
        List<Long> allIds() { return otherParent == null ? List.of(parent, child, sibling) : List.of(parent, otherParent, child, sibling); }
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class TokenConfig {
        @Bean JwtTokenProvider jwtTokenProvider() {
            return new JwtTokenProvider(new JwtProperties(TestCryptoKeys.dummyKey(4), Duration.ofMinutes(30), Duration.ofDays(14)), Clock.systemUTC());
        }
    }
}
