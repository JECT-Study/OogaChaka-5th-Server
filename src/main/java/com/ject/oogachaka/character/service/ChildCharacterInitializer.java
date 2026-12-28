package com.ject.oogachaka.character.service;

import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 가족 생성과 완료 보상 트랜잭션 안에서 자녀의 첫 캐릭터를 준비한다. */
@Service
@RequiredArgsConstructor
public class ChildCharacterInitializer {

    private static final String DEFAULT_NAME = "보리꼬리";

    private final CharacterRepository characterRepository;
    private final UserService userService;

    /**
     * 호출자가 자녀임을 확인한 뒤 사용한다. 앱의 생성 API와 같은 사용자 → 캐릭터 잠금 순서를 지킨다.
     * 잠금 조회로 앞선 생성의 커밋을 확인하며, 기존 이름·성장·경험치는 바꾸지 않는다.
     * 보상 시 누락분을 만들더라도 과거 미션 보상을 소급하지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void initialize(Long childUserId) {
        User child = userService.lockUser(childUserId);
        if (characterRepository.findIdsByUserIdForUpdate(childUserId).isEmpty()) {
            characterRepository.save(Character.create(childUserId, initialName(child.getNickname())));
        }
    }

    // Client main 2c6e786 useCharacter.ts의 nickname.trim().slice(0, 30) 및 빈 이름 fallback과 맞춘다.
    private static String initialName(String nickname) {
        String trimmed = nickname == null ? "" : nickname.trim();
        return trimmed.isEmpty() ? DEFAULT_NAME : trimmed.substring(0, Math.min(30, trimmed.length()));
    }
}
