package com.ject.oogachaka.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.family.dto.ChildProfileUpdateRequest;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

/** 부분 변경·이미지 오류 시 변경 순서를 검증한다. 권한·DB 원자성은 가족 서비스/DB 테스트 경계에 둔다. */
@ExtendWith(MockitoExtension.class)
class ChildProfileServiceTest {
    @Mock private UserService users;
    @Mock private FamilyService families;
    @Mock private ImageService images;
    @InjectMocks private UserProfileService service;

    // 닉네임만·사진만·동시·빈 객체 요청에서 생략한 필드는 유지하고 잔액은 바꾸지 않는다.
    @ParameterizedTest
    @CsvSource({"새이름,,새이름,https://example.com/old.png",
        ",https://example.com/new.png,기존,https://example.com/new.png",
        "새이름,https://example.com/new.png,새이름,https://example.com/new.png",
        ",,기존,https://example.com/old.png"})
    void 선택한_필드만_변경한다(String nickname, String photo, String expectedName, String expectedPhoto) {
        User child = child();
        when(families.lockChildForProfileUpdate(1L, 2L)).thenReturn(child);
        var request = request(nickname, photo);

        var response = service.updateChildProfile(1L, 2L, request, null);

        assertThat(response.nickname()).isEqualTo(expectedName);
        assertThat(response.profileImageUrl()).isEqualTo(expectedPhoto);
        assertThat(child.getPoint()).isEqualTo(500);
        verifyNoInteractions(images);
    }

    // 파일 저장/검증이 실패하면 닉네임을 먼저 바꾸지 않아 엔티티의 두 값이 모두 이전 값이다.
    @Test
    void 사진_저장_실패_전에_닉네임을_변경하지_않는다() {
        User child = child();
        when(families.lockChildForProfileUpdate(1L, 2L)).thenReturn(child);
        when(images.store(eq(1L), any())).thenThrow(new BusinessException(ErrorCode.INVALID_REQUEST));
        var file = new MockMultipartFile("file", "bad.png", "image/png", new byte[]{1});

        assertThatThrownBy(() -> service.updateChildProfile(1L, 2L, request("새이름", null), file))
            .isInstanceOf(BusinessException.class);
        assertThat(child.getNickname()).isEqualTo("기존");
        assertThat(child.getProfileImageUrl()).isEqualTo("https://example.com/old.png");
    }

    // 보호 URL 직접 지정이나 파일·URL 동시 지정은 저장 전에 거부하고 이전 두 값을 유지한다.
    @Test
    void 허용하지_않는_사진_연결을_거부한다() {
        User child = child();
        when(families.lockChildForProfileUpdate(1L, 2L)).thenReturn(child);
        assertThatThrownBy(() -> service.updateChildProfile(1L, 2L,
            request("새이름", "/api/v1/images/forbidden"), null)).isInstanceOf(BusinessException.class);
        var file = new MockMultipartFile("file", "new.png", "image/png", new byte[]{1});
        assertThatThrownBy(() -> service.updateChildProfile(1L, 2L,
            request("새이름", "https://example.com/new.png"), file)).isInstanceOf(BusinessException.class);
        assertThat(child.getNickname()).isEqualTo("기존");
        assertThat(child.getProfileImageUrl()).isEqualTo("https://example.com/old.png");
        verifyNoInteractions(images);
    }

    private User child() {
        User child = User.createChild("기존", "https://example.com/old.png");
        child.changePoint(500);
        return child;
    }

    private ChildProfileUpdateRequest request(String nickname, String photo) {
        var request = new ChildProfileUpdateRequest();
        if (nickname != null) request.setNickname(nickname);
        if (photo != null) request.setProfileImageUrl(photo);
        return request;
    }
}
