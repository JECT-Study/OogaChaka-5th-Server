package com.ject.oogachaka.user.service;

import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.service.FamilyService;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.dto.UserProfileResponse;
import com.ject.oogachaka.user.dto.UserProfileUpdateRequest;
import com.ject.oogachaka.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserProfileService {

    private final UserService userService;
    private final FamilyService familyService;

    public UserProfileResponse getMyProfile(Long userId) {
        User user = userService.getUser(userId);
        FamilyRole familyRole = familyService.findFamilyRole(userId).orElse(null);
        return UserProfileResponse.of(user, familyRole);
    }

    @Transactional
    public UserProfileResponse updateMyProfile(Long userId, UserProfileUpdateRequest request) {
        User user = userService.getUser(userId);
        FamilyRole familyRole = familyService.findFamilyRole(userId).orElse(null);
        if (familyRole == FamilyRole.CHILD) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        user.updateProfile(request.nickname(), request.profileImageUrl());
        return UserProfileResponse.of(user, familyRole);
    }
}
