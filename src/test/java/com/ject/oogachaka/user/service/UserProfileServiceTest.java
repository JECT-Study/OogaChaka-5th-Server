package com.ject.oogachaka.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.dto.UserProfileUpdateRequest;
import com.ject.oogachaka.user.entity.User;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/** 사용자·가족 서비스는 목 객체이며, 사용자 확인 순서·인증 ID 전달·수정 권한은 실제 User 프로필 값으로 검증한다. */
@ExtendWith(MockitoExtension.class)
class UserProfileServiceTest {
    private static final Long USER_ID = 7L;
    private static final String IMAGE = "https://example.com/cloud.png";

    @Mock private UserService userService;
    @Mock private FamilyService familyService;
    @InjectMocks private UserProfileService service;

    // 부모와 자녀 모두 조회할 수 있고 실제 사용자 확인 뒤 같은 인증 userId로 역할을 구한다.
    @ParameterizedTest
    @EnumSource(FamilyRole.class)
    void 조회는_사용자_확인_후_인증_ID로_역할을_구한다(FamilyRole role) {
        User user = profile();
        when(userService.getUser(USER_ID)).thenReturn(user);
        when(familyService.findFamilyRole(USER_ID)).thenReturn(Optional.of(role));

        UserProfileResponse response = service.getMyProfile(USER_ID);

        assertThat(response).isEqualTo(new UserProfileResponse(USER_ID, "구름", IMAGE, role));
        var calls = inOrder(userService, familyService);
        calls.verify(userService).getUser(USER_ID);
        calls.verify(familyService).findFamilyRole(USER_ID);
    }

    // 존재하지만 가족 미소속인 사용자도 조회 가능하며 familyRole만 null이다.
    @Test
    void 미소속_사용자_조회는_null_역할을_반환한다() {
        when(userService.getUser(USER_ID)).thenReturn(profile());
        when(familyService.findFamilyRole(USER_ID)).thenReturn(Optional.empty());

        assertThat(service.getMyProfile(USER_ID)).isEqualTo(new UserProfileResponse(USER_ID, "구름", IMAGE, null));
    }

    // 부모가 이미지만 바꾸면 기존 닉네임을 유지하고 사용자 확인 뒤 같은 인증 ID로 권한을 판정한다.
    @Test
    void 부모는_이미지만_바꾸고_생략한_닉네임은_유지한다() {
        User user = profile();
        when(userService.lockAvailableUser(USER_ID)).thenReturn(user);
        when(familyService.findFamilyRole(USER_ID)).thenReturn(Optional.of(FamilyRole.PARENT));

        UserProfileResponse response = service.updateMyProfile(USER_ID,
            new UserProfileUpdateRequest(null, "https://example.com/sea.png"));

        assertThat(response.nickname()).isEqualTo("구름");
        assertThat(response.profileImageUrl()).isEqualTo("https://example.com/sea.png");
        assertThat(response.familyRole()).isEqualTo(FamilyRole.PARENT);
        var calls = inOrder(userService, familyService);
        calls.verify(userService).lockAvailableUser(USER_ID);
        calls.verify(familyService).findFamilyRole(USER_ID);
    }

    // 미소속 사용자가 닉네임만 보내면 기존 이미지 URL을 유지하고 역할은 null이다.
    @Test
    void 미소속_사용자는_닉네임만_바꾸고_이미지는_유지한다() {
        when(userService.lockAvailableUser(USER_ID)).thenReturn(profile());
        when(familyService.findFamilyRole(USER_ID)).thenReturn(Optional.empty());

        UserProfileResponse response = service.updateMyProfile(USER_ID, new UserProfileUpdateRequest("바다", null));

        assertThat(response.nickname()).isEqualTo("바다");
        assertThat(response.profileImageUrl()).isEqualTo(IMAGE);
        assertThat(response.familyRole()).isNull();
    }

    // 자녀의 수정은 FORBIDDEN이며 기존 닉네임과 이미지가 모두 유지된다.
    @Test
    void 자녀의_수정은_프로필을_바꾸기_전에_거절한다() {
        User user = profile();
        when(userService.lockAvailableUser(USER_ID)).thenReturn(user);
        when(familyService.findFamilyRole(USER_ID)).thenReturn(Optional.of(FamilyRole.CHILD));

        assertThatThrownBy(() -> service.updateMyProfile(USER_ID,
            new UserProfileUpdateRequest("바다", "https://example.com/sea.png")))
            .isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(user.getNickname()).isEqualTo("구름");
        assertThat(user.getProfileImageUrl()).isEqualTo(IMAGE);
    }

    // 없는 사용자의 GET/PATCH는 가족 조회 전에 USER_NOT_FOUND로 끝난다.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void 없는_사용자는_가족_조회_전에_거절한다(boolean update) {
        if (update) when(userService.lockAvailableUser(USER_ID)).thenThrow(new BusinessException(ErrorCode.USER_NOT_FOUND));
        else when(userService.getUser(USER_ID)).thenThrow(new BusinessException(ErrorCode.USER_NOT_FOUND));

        assertThatThrownBy(() -> {
            if (update) service.updateMyProfile(USER_ID, new UserProfileUpdateRequest("바다", null));
            else service.getMyProfile(USER_ID);
        }).isInstanceOfSatisfying(BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
        verifyNoInteractions(familyService);
    }

    private User profile() {
        User user = User.create("구름");
        ReflectionTestUtils.setField(user, "id", USER_ID);
        user.updateProfile(null, IMAGE);
        return user;
    }
}
