package com.ject.oogachaka.family.service;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.FamilyMemberRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FamilyService {

    private final FamilyMemberRepository familyMemberRepository;

    // 사용자와 같은 가족의 부모 ID를 구성원의 직접 사용자 링크에서 찾는다. 미소속이면 빈 목록이다.
    public List<Long> listParentUserIds(Long userId) {
        return familyMemberRepository.findByUserId(userId)
            .map(member -> familyMemberRepository.findAllByFamilyIdAndFamilyRole(member.getFamilyId(), FamilyRole.PARENT))
            .map(parents -> parents.stream().map(FamilyMember::getUserId).toList())
            .orElse(List.of());
    }
}
