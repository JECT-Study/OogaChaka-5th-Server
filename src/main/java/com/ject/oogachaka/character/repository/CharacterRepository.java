package com.ject.oogachaka.character.repository;

import com.ject.oogachaka.character.entity.Character;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CharacterRepository extends JpaRepository<Character, Long> {

    Optional<Character> findFirstByUserIdOrderByIdAsc(Long userId);

    boolean existsByUserId(Long userId);
}
