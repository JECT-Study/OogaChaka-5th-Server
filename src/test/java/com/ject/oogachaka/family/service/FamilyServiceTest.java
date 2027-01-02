package com.ject.oogachaka.family.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.dto.FamilyCreateRequest;
import com.ject.oogachaka.family.dto.FamilyInviteCodeResponse;
import com.ject.oogachaka.family.dto.FamilyMemberResponse;
import com.ject.oogachaka.family.dto.FamilyResponse;
import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.repository.FamilyRepository;
import com.ject.oogachaka.family.repository.InviteCodeStore.InviteCode;
import com.ject.oogachaka.family.repository.InviteCodeStore;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

/** 가족 생성·조회를 검증한다. 가족·초대코드 저장소와 사용자 서비스는 목 객체다. */
@ExtendWith(MockitoExtension.class)
class FamilyServiceTest {

    private static final FamilyCreateRequest REQUEST = new FamilyCreateRequest("차카", "https://example.com/child.png");
    private static final InviteCode INVITE_CODE = new InviteCode("K7MP2Q", OffsetDateTime.parse("2026-11-26T05:00:00Z"));

    @Mock
    private FamilyMemberRepository familyMemberRepository;

    @Mock
    private UserService userService;

    @Mock
    private FamilyRepository familyRepository;

    @Mock
    private InviteCodeStore inviteCodeStore;

    @InjectMocks
    private FamilyService service;

    // 인증 User ID와 구성원 PK가 달라도 직접 userId 링크로 역할을 찾는다.
    @Test
    void 구성원_PK가_아닌_사용자_ID로_역할을_찾는다() {
        when(familyMemberRepository.findByUserId(7L))
            .thenReturn(Optional.of(member(20L, 5L, 7L, FamilyRole.CHILD)));

        assertThat(service.findFamilyRole(7L)).contains(FamilyRole.CHILD);
        verify(familyMemberRepository, never()).findById(any());
    }

    // 가족 미소속은 필수 소속 조회 오류 없이 선택 역할이 비어 있다.
    @Test
    void 미소속_사용자의_역할은_비어_있다() {
        when(familyMemberRepository.findByUserId(7L)).thenReturn(Optional.empty());

        assertThat(service.findFamilyRole(7L)).isEmpty();
        verifyNoInteractions(userService);
    }

    // 구성원과 같은 가족의 PARENT 구성원을 찾아 그 사용자 ID를 돌려준다.
    @Test
    void 같은_가족의_부모_사용자_ID를_찾는다() {
        when(familyMemberRepository.findByUserId(3L)).thenReturn(Optional.of(member(20L, 5L, 3L, FamilyRole.CHILD)));
        when(familyMemberRepository.findAllByFamilyIdAndFamilyRole(5L, FamilyRole.PARENT))
            .thenReturn(List.of(member(21L, 5L, 1L, FamilyRole.PARENT), member(22L, 5L, 2L, FamilyRole.PARENT)));

        assertThat(service.listParentUserIds(3L)).containsExactly(1L, 2L);
    }

    // 사용자의 직접 구성원 링크가 없으면 부모 수신자 목록이 비어 있다.
    @Test
    void 가족이_없으면_빈_목록이다() {
        when(familyMemberRepository.findByUserId(3L)).thenReturn(Optional.empty());
        assertThat(service.listParentUserIds(3L)).isEmpty();
    }

    // 이미 구성원이 있는 사용자가 가족 생성을 요청하면 FAMILY_ALREADY_JOINED로 거절한다.
    @Test
    void 이미_가족에_속하면_생성하지_않는다() {
        when(userService.lockAvailableUser(7L)).thenReturn(user(7L, "우가"));
        when(familyMemberRepository.existsByUserId(7L)).thenReturn(true);

        assertThatThrownBy(() -> service.createFamily(7L, REQUEST))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FAMILY_ALREADY_JOINED));
    }

    // 사전 조회를 통과한 뒤 같은 사용자 소속 UNIQUE가 충돌해도 기존 FAMILY_ALREADY_JOINED를 반환한다.
    @ParameterizedTest
    @ValueSource(strings = {"uk_family_member_user", "family_member.uk_family_member_user"})
    void 같은_사용자의_소속_충돌만_기존_도메인_오류로_변환한다(String constraint) {
        stubParentCreation();
        var failure = constraintFailure(ConstraintKind.UNIQUE, constraint);
        when(familyMemberRepository.save(any(FamilyMember.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.createFamily(7L, REQUEST))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FAMILY_ALREADY_JOINED));
        verifyNoInteractions(inviteCodeStore);
    }

    // 다른 UNIQUE·FK·필수 값 오류는 이미 가족에 소속됐다는 오류로 숨기지 않고 원래 저장 실패를 전파한다.
    @ParameterizedTest
    @CsvSource({"UNIQUE, uk_other", "FOREIGN_KEY, fk_family_member_user", "NOT_NULL, user_id",
        "FOREIGN_KEY, uk_family_member_user"})
    void 다른_제약_위반을_가족_중복으로_바꾸지_않는다(ConstraintKind kind, String constraint) {
        stubParentCreation();
        var failure = constraintFailure(kind, constraint);
        when(familyMemberRepository.save(any(FamilyMember.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.createFamily(7L, REQUEST)).isSameAs(failure);
        verifyNoInteractions(inviteCodeStore);
    }

    // Hibernate 제약 정보가 없는 저장 오류도 409 도메인 오류로 변환하지 않는다.
    @Test
    void 제약을_확인할_수_없는_저장_실패는_그대로_전파한다() {
        stubParentCreation();
        var failure = new DataIntegrityViolationException("test storage failure");
        when(familyMemberRepository.save(any(FamilyMember.class))).thenThrow(failure);

        assertThatThrownBy(() -> service.createFamily(7L, REQUEST)).isSameAs(failure);
        verifyNoInteractions(inviteCodeStore);
    }

    // 미가입 사용자가 자녀 프로필로 가족을 만들면 부모만 연결된 두 구성원과 자녀 초대코드를 반환한다.
    @Test
    void 부모와_자녀를_같은_가족에_등록하고_초대코드를_반환한다() {
        LocalDateTime createdAt = LocalDateTime.parse("2026-11-24T05:00:00");
        when(userService.lockAvailableUser(7L)).thenReturn(user(7L, "우가"));
        User child = User.createChild("차카", "https://example.com/child.png");
        ReflectionTestUtils.setField(child, "id", 8L);
        when(userService.createChildUser("차카", "https://example.com/child.png")).thenReturn(child);
        when(inviteCodeStore.issue(5L)).thenReturn(INVITE_CODE);
        when(familyRepository.save(any(Family.class))).thenAnswer(invocation -> {
            Family family = invocation.getArgument(0);
            ReflectionTestUtils.setField(family, "id", 5L);
            ReflectionTestUtils.setField(family, "createdAt", createdAt);
            return family;
        });
        when(familyMemberRepository.save(any(FamilyMember.class))).thenAnswer(invocation -> {
            FamilyMember member = invocation.getArgument(0);
            ReflectionTestUtils.setField(member, "id", member.getFamilyRole() == FamilyRole.PARENT ? 21L : 22L);
            return member;
        });

        FamilyResponse response = service.createFamily(7L, REQUEST);

        ArgumentCaptor<FamilyMember> savedMembers = ArgumentCaptor.forClass(FamilyMember.class);
        verify(familyMemberRepository, times(2)).save(savedMembers.capture());
        assertThat(savedMembers.getAllValues()).satisfiesExactly(parent -> {
            assertThat(parent.getUserId()).isEqualTo(7L);
            assertThat(parent.getFamilyId()).isEqualTo(5L);
            assertThat(parent.getFamilyRole()).isEqualTo(FamilyRole.PARENT);
            assertThat(parent.getConnectedAt()).isEqualTo(createdAt);
        }, childMember -> {
            assertThat(childMember.getUserId()).isEqualTo(8L);
            assertThat(childMember.getFamilyId()).isEqualTo(5L);
            assertThat(childMember.getFamilyRole()).isEqualTo(FamilyRole.CHILD);
            assertThat(childMember.getConnectedAt()).isNull();
        });
        assertThat(response.familyId()).isEqualTo(5L);
        assertThat(response.inviteCode()).isEqualTo(INVITE_CODE.code());
        assertThat(response.inviteCodeExpiresAt()).isEqualTo(INVITE_CODE.expiresAt());
        assertThat(response.members()).containsExactly(
            new FamilyMemberResponse(7L, "우가", null, FamilyRole.PARENT, true),
            new FamilyMemberResponse(8L, "차카", "https://example.com/child.png", FamilyRole.CHILD, false));
    }

    // 구성원이 없는 사용자가 내 가족을 조회하면 FAMILY_NOT_FOUND를 반환한다.
    @Test
    void 미가입_사용자는_내_가족을_조회할_수_없다() {
        when(familyMemberRepository.findByUserId(7L)).thenReturn(Optional.empty());
        when(userService.getUser(7L)).thenReturn(user(7L, "우가"));

        assertThatThrownBy(() -> service.getMyFamily(7L))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FAMILY_NOT_FOUND));
    }

    // 존재하지 않는 사용자는 직접 구성원 조회로 바뀌어도 USER_NOT_FOUND라는 기존 오류를 유지한다.
    @Test
    void 존재하지_않는_사용자는_사용자_없음_오류를_반환한다() {
        when(familyMemberRepository.findByUserId(7L)).thenReturn(Optional.empty());
        when(userService.getUser(7L)).thenThrow(new BusinessException(ErrorCode.USER_NOT_FOUND));

        assertThatThrownBy(() -> service.getFamilyMemberByUserId(7L))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
    }

    // 부모에게 현재 코드와 가입 순서대로 짝지은 사용자를 반환하며, 자녀 연결 여부는 첫 입장 시각 유무를 따른다.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void 부모에게_현재_코드와_구성원별_연결_상태를_가입_순서대로_반환한다(boolean connected) {
        Family family = Family.create();
        ReflectionTestUtils.setField(family, "id", 5L);
        User parent = user(8L, "우가");
        User child = user(7L, "차카");
        ReflectionTestUtils.setField(child, "profileImageUrl", "https://example.com/child.png");
        FamilyMember parentMember = member(21L, 5L, 8L, FamilyRole.PARENT);
        FamilyMember childMember = member(22L, 5L, 7L, FamilyRole.CHILD);
        if (connected) {
            childMember.connect(LocalDateTime.parse("2026-11-24T05:01:00"));
        }
        when(familyMemberRepository.findByUserId(8L)).thenReturn(Optional.of(parentMember));
        when(familyRepository.findById(5L)).thenReturn(Optional.of(family));
        when(familyMemberRepository.findAllByFamilyIdOrderByIdAsc(5L)).thenReturn(List.of(parentMember, childMember));
        when(userService.listUsers(List.of(8L, 7L))).thenReturn(List.of(child, parent));

        when(inviteCodeStore.find(5L)).thenReturn(Optional.of(INVITE_CODE));

        FamilyResponse response = service.getMyFamily(8L);

        assertThat(response.familyId()).isEqualTo(5L);
        assertThat(response.inviteCode()).isEqualTo(INVITE_CODE.code());
        assertThat(response.inviteCodeExpiresAt()).isEqualTo(INVITE_CODE.expiresAt());
        assertThat(response.members()).containsExactly(
            new FamilyMemberResponse(8L, "우가", null, FamilyRole.PARENT, true),
            new FamilyMemberResponse(7L, "차카", "https://example.com/child.png", FamilyRole.CHILD, connected));
    }

    // 자녀가 자기 가족을 조회하면 초대코드 저장소에 접근하지 않고 코드와 만료 시각을 null로 반환한다.
    @Test
    void 자녀에게는_초대코드를_공개하지_않는다() {
        Family family = Family.create();
        ReflectionTestUtils.setField(family, "id", 5L);
        User child = user(7L, "차카");
        FamilyMember childMember = member(22L, 5L, 7L, FamilyRole.CHILD);
        when(familyMemberRepository.findByUserId(7L)).thenReturn(Optional.of(childMember));
        when(familyRepository.findById(5L)).thenReturn(Optional.of(family));
        when(familyMemberRepository.findAllByFamilyIdOrderByIdAsc(5L)).thenReturn(List.of(childMember));
        when(userService.listUsers(List.of(7L))).thenReturn(List.of(child));

        FamilyResponse response = service.getMyFamily(7L);

        assertThat(response.inviteCode()).isNull();
        assertThat(response.inviteCodeExpiresAt()).isNull();
        verifyNoInteractions(inviteCodeStore);
    }

    // 공백과 소문자가 섞인 코드로 입장하면 같은 자녀 ID를 반환하고, 첫 입장에서만 연결 시각을 기록한다.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void 정규화한_코드로_기존_자녀를_찾아_첫_연결만_기록한다(boolean alreadyConnected) {
        FamilyMember child = member(22L, 5L, 43L, FamilyRole.CHILD);
        LocalDateTime previousConnection = LocalDateTime.parse("2026-11-01T09:30:00");
        if (alreadyConnected) {
            child.connect(previousConnection);
        }
        when(inviteCodeStore.consume("K7MP2Q")).thenReturn(Optional.of(5L));
        when(familyRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(Family.create()));
        when(familyMemberRepository.findAllByFamilyIdAndFamilyRole(5L, FamilyRole.CHILD)).thenReturn(List.of(child));
        when(userService.lockUser(43L)).thenReturn(user(43L, "차카"));

        ChildJoinResult result = service.joinAsChild(" k7Mp2q ");

        assertThat(result).isEqualTo(new ChildJoinResult(43L, !alreadyConnected));
        if (alreadyConnected) {
            assertThat(child.getConnectedAt()).isEqualTo(previousConnection);
        } else {
            assertThat(child.getConnectedAt()).isNotNull();
        }
    }

    // 소비할 코드가 없으면 구성원과 사용자를 조회하지 않고 FAMILY_INVITE_CODE_NOT_FOUND를 반환한다.
    @Test
    void 유효한_코드가_없으면_입장을_거절한다() {
        when(inviteCodeStore.consume("K7MP2Q")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.joinAsChild("K7MP2Q"))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FAMILY_INVITE_CODE_NOT_FOUND));
        verifyNoInteractions(familyMemberRepository, userService);
    }

    // 가족 생성 롤백 후 코드만 남아 자녀 구성원을 찾을 수 없으면 FAMILY_INVITE_CODE_NOT_FOUND를 반환한다.
    @Test
    void 코드가_가리키는_가족에_자녀가_없으면_입장을_거절한다() {
        when(inviteCodeStore.consume("K7MP2Q")).thenReturn(Optional.of(5L));
        when(familyRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(Family.create()));
        when(familyMemberRepository.findAllByFamilyIdAndFamilyRole(5L, FamilyRole.CHILD)).thenReturn(List.of());

        assertThatThrownBy(() -> service.joinAsChild("K7MP2Q"))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FAMILY_INVITE_CODE_NOT_FOUND));
    }

    // 가족에 가입하지 않은 사용자가 재발급을 요청하면 FAMILY_NOT_FOUND를 반환한다.
    @Test
    void 미가입_사용자는_초대코드를_재발급할_수_없다() {
        when(userService.getUser(7L)).thenReturn(user(7L, "우가"));

        assertThatThrownBy(() -> service.reissueInviteCode(7L))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FAMILY_NOT_FOUND));
    }

    // 자녀가 재발급을 요청하면 FORBIDDEN을 반환하고 새 코드를 생성하지 않는다.
    @Test
    void 자녀는_초대코드를_재발급할_수_없다() {
        when(familyMemberRepository.findByUserId(43L)).thenReturn(Optional.of(member(22L, 5L, 43L, FamilyRole.CHILD)));

        assertThatThrownBy(() -> service.reissueInviteCode(43L))
            .isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoInteractions(inviteCodeStore);
    }

    // 부모가 재발급을 요청하면 부모 구성원의 가족 ID로 발급한 코드와 만료 시각을 반환한다.
    @Test
    void 부모에게_새_초대코드와_만료_시각을_반환한다() {
        when(familyRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(Family.create()));
        when(familyMemberRepository.findByUserId(7L)).thenReturn(Optional.of(member(21L, 5L, 7L, FamilyRole.PARENT)));
        when(inviteCodeStore.issue(5L)).thenReturn(INVITE_CODE);

        FamilyInviteCodeResponse response = service.reissueInviteCode(7L);

        assertThat(response.inviteCode()).isEqualTo(INVITE_CODE.code());
        assertThat(response.inviteCodeExpiresAt()).isEqualTo(INVITE_CODE.expiresAt());
    }

    private void stubParentCreation() {
        when(userService.lockAvailableUser(7L)).thenReturn(user(7L, "우가"));
        Family family = Family.create();
        ReflectionTestUtils.setField(family, "id", 5L);
        ReflectionTestUtils.setField(family, "createdAt", LocalDateTime.parse("2026-11-24T05:00:00"));
        when(familyRepository.save(any(Family.class))).thenReturn(family);
    }

    private DataIntegrityViolationException constraintFailure(ConstraintKind kind, String constraint) {
        var cause = new ConstraintViolationException("test constraint failure",
            new SQLException("test constraint failure", "23000"), kind, constraint);
        return new DataIntegrityViolationException("test storage failure", cause);
    }

    private User user(Long id, String nickname) {
        User user = User.create(nickname);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private FamilyMember member(Long id, Long familyId, Long userId, FamilyRole role) {
        FamilyMember member = FamilyMember.create(familyId, userId, role);
        ReflectionTestUtils.setField(member, "id", id);
        return member;
    }
}
