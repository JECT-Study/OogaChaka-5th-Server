package com.ject.oogachaka.user.entity;

import com.ject.oogachaka.global.entity.BaseTimeEntity;
import com.ject.oogachaka.global.image.ImageUrls;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.*;
import org.hibernate.annotations.DynamicUpdate;

/** 사용자. 가족 소속과 역할은 FamilyMember가 관리한다. */
@Getter
@Entity
@Table(name = "users")
// 푸시 설정과 다른 사용자 정보 변경이 서로의 오래된 값을 덮어쓰지 않게 변경 컬럼만 갱신한다.
@DynamicUpdate
@Builder(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class User extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 30)
    private String nickname;

    @Column(nullable = false)
    private long point;

    @Builder.Default
    @Column(nullable = false)
    private boolean pushEnabled = true;

    @Column(length = 2048)
    private String profileImageUrl;

    @Column(length = 36, unique = true)
    private String profileImageId;

    /** null이면 이용 가능하다. 탈퇴해도 계정과 기존 기록은 삭제하지 않는다. */
    @Column
    private LocalDateTime deactivatedAt;

    public boolean isAvailable() {
        return deactivatedAt == null;
    }

    public void deactivate(LocalDateTime now) {
        if (deactivatedAt == null) {
            deactivatedAt = now;
            pushEnabled = false;
        }
    }

    public static User create(String nickname) {
        return User.builder()
                .nickname(nickname)
                .point(0)
                .build();
    }

    // 자녀는 로그인 없이 부모가 정한 닉네임·이미지로 만든다.
    public static User createChild(String nickname, String profileImageUrl) {
        return User.builder()
                .nickname(nickname)
                .profileImageUrl(profileImageUrl)
                .point(0)
                .build();
    }

    public void updateProfile(String nickname, String profileImageUrl) {
        if (nickname != null) {
            this.nickname = nickname;
        }
        if (profileImageUrl != null) {
            this.profileImageUrl = profileImageUrl;
            this.profileImageId = null;
        }
    }

    public void updatePushEnabled(boolean pushEnabled) {
        this.pushEnabled = pushEnabled;
    }

    /** 잔액 검증을 마친 뒤 포인트를 바꾼다. 검증은 PointService·UserService가 담당한다. */
    public void changePoint(long point) {
        this.point = point;
    }

    public void updateProfileImage(String imageId) {
        this.profileImageId = imageId;
        this.profileImageUrl = null;
    }

    public String getProfileImageUrl() {
        return profileImageId == null ? profileImageUrl : ImageUrls.fromId(profileImageId);
    }
}
