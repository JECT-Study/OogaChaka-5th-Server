package com.ject.oogachaka.user.service;

import com.ject.oogachaka.family.dto.ChildProfileUpdateRequest;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.ImageUrls;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.dto.UserProfileUpdateRequest;
import com.ject.oogachaka.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserProfileService {

    private final UserService userService;
    private final FamilyService familyService;
    private final ImageService imageService;

    public UserProfileResponse getMyProfile(Long userId) {
        User user = userService.getUser(userId);
        FamilyRole familyRole = familyService.findFamilyRole(userId).orElse(null);
        return UserProfileResponse.of(user, familyRole);
    }

    @Transactional
    public UserProfileResponse updateMyProfile(Long userId, UserProfileUpdateRequest request) {
        return updateMyProfile(userId, request, null);
    }

    @Transactional
    public UserProfileResponse updateMyProfile(Long userId, UserProfileUpdateRequest request, MultipartFile file) {
        User user = userService.lockAvailableUser(userId);
        FamilyRole familyRole = familyService.findFamilyRole(userId).orElse(null);
        if (familyRole == FamilyRole.CHILD) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return updateProfile(userId, user, familyRole, request.nickname(), request.profileImageUrl(), file);
    }

    @Transactional
    public UserProfileResponse updateChildProfile(Long parentUserId, Long childUserId,
        ChildProfileUpdateRequest request, MultipartFile file) {
        User child = familyService.lockChildForProfileUpdate(parentUserId, childUserId);
        return updateProfile(parentUserId, child, FamilyRole.CHILD,
            request.getNickname(), request.getProfileImageUrl(), file);
    }

    private UserProfileResponse updateProfile(Long ownerUserId, User user, FamilyRole role,
        String nickname, String profileImageUrl, MultipartFile file) {
        if (ImageUrls.isProtected(profileImageUrl) || (file != null && profileImageUrl != null)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String previousImageId = user.getProfileImageId();
        String newImageId = file == null ? null : imageService.store(ownerUserId, file);
        user.updateProfile(nickname, profileImageUrl);
        if (newImageId != null) {
            user.updateProfileImage(newImageId);
        }
        if (previousImageId != null && !previousImageId.equals(user.getProfileImageId())) {
            imageService.deleteIfUnlinked(previousImageId);
        }
        return UserProfileResponse.of(user, role);
    }
}
