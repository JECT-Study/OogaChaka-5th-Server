package com.ject.oogachaka.family.service;

import com.ject.oogachaka.character.service.ChildCharacterInitializer;
import com.ject.oogachaka.family.dto.FamilyCreateRequest;
import com.ject.oogachaka.family.dto.FamilyInviteCodeResponse;
import com.ject.oogachaka.family.dto.FamilyMemberResponse;
import com.ject.oogachaka.family.dto.FamilyResponse;
import com.ject.oogachaka.family.entity.Family;
import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import com.ject.oogachaka.family.repository.FamilyRepository;
import com.ject.oogachaka.family.repository.InviteCodeStore;
import com.ject.oogachaka.family.repository.InviteCodeStore.InviteCode;
import com.ject.oogachaka.global.exception.BusinessException;
import com.ject.oogachaka.global.image.ImageUrls;
import com.ject.oogachaka.global.image.service.ImageService;
import com.ject.oogachaka.global.response.code.ErrorCode;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FamilyService {

    private final FamilyMemberRepository familyMemberRepository;
    private final UserService userService;
    private final FamilyRepository familyRepository;
    private final InviteCodeStore inviteCodeStore;
    private final ImageService imageService;
    private final ChildCharacterInitializer childCharacterInitializer;

    public Optional<FamilyRole> findFamilyRole(Long userId) {
        return familyMemberRepository.findByUserId(userId).map(FamilyMember::getFamilyRole);
    }

    // 사용자와 같은 가족의 부모 ID를 구성원의 직접 사용자 링크에서 찾는다. 미소속이면 빈 목록이다.
    public List<Long> listParentUserIds(Long userId) {
        return familyMemberRepository.findByUserId(userId)
            .map(member -> familyMemberRepository.findAllByFamilyIdAndFamilyRole(member.getFamilyId(), FamilyRole.PARENT))
            .map(parents -> parents.stream().map(FamilyMember::getUserId).toList())
            .orElse(List.of());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FamilyResponse createFamily(Long userId, FamilyCreateRequest request) {
        return createFamily(userId, request, null);
    }

    // 캐릭터 생성의 사용자 → 캐릭터 잠금 조회가 다른 자녀의 빈 인덱스 범위를 잠그지 않게 한다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FamilyResponse createFamily(Long userId, FamilyCreateRequest request, MultipartFile file) {
        User user = userService.getUser(userId);
        if (familyMemberRepository.existsByUserId(userId)) {
            throw new BusinessException(ErrorCode.FAMILY_ALREADY_JOINED);
        }
        if (ImageUrls.isProtected(request.childProfileImageUrl()) || (file != null && request.childProfileImageUrl() != null)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        Family family = familyRepository.save(Family.create());
        FamilyMember parent = FamilyMember.create(family.getId(), userId, FamilyRole.PARENT);
        parent.connect(family.getCreatedAt());
        try {
            parent = familyMemberRepository.save(parent);
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                && violation.getKind() == ConstraintKind.UNIQUE
                && ("uk_family_member_user".equals(violation.getConstraintName())
                    || "family_member.uk_family_member_user".equals(violation.getConstraintName()))) {
                throw new BusinessException(ErrorCode.FAMILY_ALREADY_JOINED);
            }
            throw exception;
        }

        User childUser = userService.createChildUser(request.childNickname(), request.childProfileImageUrl());
        FamilyMember child = familyMemberRepository.save(FamilyMember.create(family.getId(), childUser.getId(), FamilyRole.CHILD));
        childCharacterInitializer.initialize(childUser.getId());
        if (file != null) {
            childUser.updateProfileImage(imageService.store(userId, file));
            // 이미지 저장·연결 실패는 Redis 초대코드를 만들기 전에 확인한다.
            familyRepository.flush();
        }

        InviteCode inviteCode = inviteCodeStore.issue(family.getId());
        return FamilyResponse.of(family, inviteCode,
            List.of(FamilyMemberResponse.of(parent, user), FamilyMemberResponse.of(child, childUser)));
    }

    public FamilyResponse getMyFamily(Long userId) {
        FamilyMember familyMember = getFamilyMemberByUserId(userId);
        Family family = familyRepository.findById(familyMember.getFamilyId())
            .orElseThrow(() -> new BusinessException(ErrorCode.FAMILY_NOT_FOUND));

        List<FamilyMember> members = familyMemberRepository.findAllByFamilyIdOrderByIdAsc(family.getId());
        List<Long> userIds = members.stream().map(FamilyMember::getUserId).toList();
        Map<Long, User> usersById = userService.listUsers(userIds).stream()
            .collect(Collectors.toMap(User::getId, Function.identity()));

        // 초대코드는 자녀를 초대하는 부모에게만 보여 준다.
        InviteCode inviteCode = familyMember.getFamilyRole() == FamilyRole.PARENT
            ? inviteCodeStore.find(family.getId()).orElse(null) : null;
        return FamilyResponse.of(family, inviteCode, members.stream()
            .map(member -> FamilyMemberResponse.of(member, usersById.get(member.getUserId())))
            .toList());
    }

    /**
     * 가족 단위 제한(예: 판매 중 상품 수)을 지키려고 가족 행을 잠근다. 같은 가족의 요청은 커밋까지 순서대로 처리된다.
     * MySQL REPEATABLE READ의 일반 조회는 첫 조회 시점 스냅샷을 보므로, 잠금 뒤 최신 값이 필요한 조회는 잠금 조회여야 한다.
     */
    @Transactional
    public void lockFamily(Long familyId) {
        familyRepository.findByIdForUpdate(familyId)
            .orElseThrow(() -> new BusinessException(ErrorCode.FAMILY_NOT_FOUND));
    }

    public FamilyMember getFamilyMemberByUserId(Long userId) {
        FamilyMember member = familyMemberRepository.findByUserId(userId).orElse(null);
        if (member != null) {
            return member;
        }
        // 미가입과 존재하지 않는 사용자의 기존 오류 응답을 구분한다.
        userService.getUser(userId);
        throw new BusinessException(ErrorCode.FAMILY_NOT_FOUND);
    }

    public List<Long> listUserIds(Long familyId, FamilyRole role) {
        List<FamilyMember> members = familyMemberRepository.findAllByFamilyIdAndFamilyRole(familyId, role);
        return members.stream().map(FamilyMember::getUserId).toList();
    }

    @Transactional
    public ChildJoinResult joinAsChild(String inviteCode) {
        Long familyId = inviteCodeStore.consume(normalizeInviteCode(inviteCode))
            .orElseThrow(() -> new BusinessException(ErrorCode.FAMILY_INVITE_CODE_NOT_FOUND));
        // 가족 생성이 롤백되면 자녀 구성원 없이 초대코드만 Redis에 최대 48시간 남을 수 있다.
        FamilyMember child = familyMemberRepository.findAllByFamilyIdAndFamilyRole(familyId, FamilyRole.CHILD)
            .stream().findFirst()
            .orElseThrow(() -> new BusinessException(ErrorCode.FAMILY_INVITE_CODE_NOT_FOUND));
        Long userId = child.getUserId();

        boolean firstConnection = child.getConnectedAt() == null;
        if (firstConnection) {
            child.connect(LocalDateTime.now());
        }
        return new ChildJoinResult(userId, firstConnection);
    }

    public FamilyInviteCodeResponse reissueInviteCode(Long userId) {
        FamilyMember member = getFamilyMemberByUserId(userId);
        if (member.getFamilyRole() != FamilyRole.PARENT) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return FamilyInviteCodeResponse.from(inviteCodeStore.issue(member.getFamilyId()));
    }

    // 초대코드는 영문 대문자와 숫자로만 발급한다.
    private String normalizeInviteCode(String inviteCode) {
        return inviteCode.strip().toUpperCase(Locale.ROOT);
    }
}
