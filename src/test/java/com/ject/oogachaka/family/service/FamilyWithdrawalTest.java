package com.ject.oogachaka.family.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.repository.FamilyRepository;
import com.ject.oogachaka.family.repository.InviteCodeStore;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** 탈퇴 대상 결정과 이용 중지 정책만 확인한다. DB 잠금·롤백·Redis는 목 객체로 검증하지 않는다. */
@ExtendWith(MockitoExtension.class)
class FamilyWithdrawalTest {
    @Mock private FamilyMemberRepository members;
    @Mock private FamilyRepository families;
    @Mock private UserService users;
    @Mock private InviteCodeStore invites;
    @Mock private ImageService images;
    @InjectMocks private FamilyService service;

    // 다른 이용 가능한 부모가 있으면 본인만 중지하고 자녀의 잔액·사진·가족 이용을 유지한다.
    @Test
    void 남은_보호자가_있으면_본인만_중지한다() {
        Family family = family();
        User first = user(1L), second = user(2L), child = user(3L);
        stub(family, first, second, child);
        when(members.findByUserId(1L)).thenReturn(Optional.of(member(1L, FamilyRole.PARENT)));

        assertThat(service.deactivateForWithdrawal(1L)).containsExactly(1L);

        assertThat(first.isAvailable()).isFalse();
        assertThat(second.isAvailable()).isTrue();
        assertThat(child.isAvailable()).isTrue();
        assertThat(child.getPoint()).isEqualTo(765);
        assertThat(child.getProfileImageUrl()).isEqualTo("https://example.com/old.png");
        assertThat(family.isAvailable()).isTrue();
        verifyNoInteractions(invites, images);
    }

    // 먼저 탈퇴한 부모를 제외하고 마지막 부모가 탈퇴하면 전원 중지하되 계정 데이터는 유지한다.
    @Test
    void 마지막_보호자는_전원을_중지하고_중복_호출도_되살리지_않는다() {
        Family family = family();
        User first = user(1L), second = user(2L), child = user(3L);
        stub(family, first, second, child);
        first.deactivate(java.time.LocalDateTime.now());
        when(members.findByUserId(2L)).thenReturn(Optional.of(member(2L, FamilyRole.PARENT)));

        assertThat(service.deactivateForWithdrawal(2L)).containsExactly(1L, 2L, 3L);
        var stoppedAt = child.getDeactivatedAt();
        assertThat(service.deactivateForWithdrawal(2L)).containsExactly(2L);

        assertThat(family.isAvailable()).isFalse();
        assertThat(List.of(first, second, child)).allMatch(user -> !user.isAvailable());
        assertThat(child.getDeactivatedAt()).isEqualTo(stoppedAt);
        assertThat(child.getPoint()).isEqualTo(765);
        assertThat(child.getNickname()).isEqualTo("기존3");
        verifyNoInteractions(invites, images);
    }

    // 자녀가 탈퇴를 요청하면 가족과 사용자를 잠그거나 사진·초대코드를 변경하지 않는다.
    @Test
    void 자녀의_본인_탈퇴를_차단한다() {
        when(members.findByUserId(3L)).thenReturn(Optional.of(member(3L, FamilyRole.CHILD)));

        assertThatThrownBy(() -> service.deactivateForWithdrawal(3L))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoInteractions(families, users, invites, images);
    }

    // 미소속으로 읽은 뒤 가족 생성이 먼저 커밋되면 잘못된 잠금 순서로 탈퇴하지 않고 재시도를 요구한다.
    @Test
    void 미소속_탈퇴와_가족_생성의_경합은_충돌로_반환한다() {
        User parent = user(1L);
        when(members.findByUserId(1L)).thenReturn(Optional.empty());
        when(users.lockUser(1L)).thenReturn(parent);
        when(members.existsByUserId(1L)).thenReturn(true);

        assertThatThrownBy(() -> service.deactivateForWithdrawal(1L))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(parent.isAvailable()).isTrue();
        verifyNoInteractions(families, invites);
    }

    // Redis에 남은 코드를 소비했더라도 중지 가족이면 자녀 연결 시각과 인증 대상을 반환하지 않는다.
    @Test
    void 중지_가족의_남은_초대코드는_입장에_쓸_수_없다() {
        Family family = family();
        family.close(java.time.LocalDateTime.now());
        when(invites.consume("ABC234")).thenReturn(Optional.of(7L));
        when(families.findByIdForUpdate(7L)).thenReturn(Optional.of(family));

        assertThatThrownBy(() -> service.joinAsChild("ABC234"))
            .isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FAMILY_INVITE_CODE_NOT_FOUND));
        verifyNoInteractions(users, members);
    }

    private void stub(Family family, User first, User second, User child) {
        when(families.findByIdForUpdate(7L)).thenReturn(Optional.of(family));
        when(members.findAllByFamilyIdOrderByIdAsc(7L)).thenReturn(List.of(
            member(1L, FamilyRole.PARENT), member(2L, FamilyRole.PARENT), member(3L, FamilyRole.CHILD)));
        when(users.lockUser(1L)).thenReturn(first);
        when(users.lockUser(2L)).thenReturn(second);
        when(users.lockUser(3L)).thenReturn(child);
    }

    private Family family() {
        Family family = Family.create();
        ReflectionTestUtils.setField(family, "id", 7L);
        return family;
    }

    private User user(Long id) {
        User user = User.createChild("기존" + id, "https://example.com/old.png");
        user.changePoint(765);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private FamilyMember member(Long id, FamilyRole role) {
        return FamilyMember.create(7L, id, role);
    }
}
