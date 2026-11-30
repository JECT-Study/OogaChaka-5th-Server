package com.ject.oogachaka.family.repository;

import com.ject.oogachaka.family.entity.FamilyMember;
import com.ject.oogachaka.family.enums.FamilyRole;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FamilyMemberRepository extends JpaRepository<FamilyMember, Long> {

    Optional<FamilyMember> findByUserId(Long userId);

    boolean existsByUserId(Long userId);

    List<FamilyMember> findAllByFamilyIdAndFamilyRole(Long familyId, FamilyRole familyRole);

    List<FamilyMember> findAllByFamilyIdOrderByIdAsc(Long familyId);
}
