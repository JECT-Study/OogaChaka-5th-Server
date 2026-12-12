package com.ject.oogachaka.user.service;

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
        User user = userService.lockUser(userId);
        FamilyRole familyRole = familyService.findFamilyRole(userId).orElse(null);
        if (familyRole == FamilyRole.CHILD) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        if (ImageUrls.isProtected(request.profileImageUrl()) || (file != null && request.profileImageUrl() != null)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        String previousImageId = user.getProfileImageId();
        user.updateProfile(request.nickname(), request.profileImageUrl());
        if (file != null) {
            user.updateProfileImage(imageService.store(userId, file));
        }
        if (previousImageId != null && !previousImageId.equals(user.getProfileImageId())) {
            imageService.deleteIfUnlinked(previousImageId);
        }
        return UserProfileResponse.of(user, familyRole);
    }
}
