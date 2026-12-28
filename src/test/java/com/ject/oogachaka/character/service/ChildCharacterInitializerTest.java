package com.ject.oogachaka.character.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ject.oogachaka.character.entity.Character;
import com.ject.oogachaka.character.enums.GrowthStage;
import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.user.entity.User;
import com.ject.oogachaka.user.service.UserService;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ChildCharacterInitializerTest {

    @Mock private CharacterRepository characterRepository;
    @Mock private UserService userService;
    @InjectMocks private ChildCharacterInitializer initializer;

    @ParameterizedTest
    @CsvSource({"' 자녀 이름 ',자녀 이름", "'',보리꼬리", "'   ',보리꼬리",
        "123456789012345678901234567890extra,123456789012345678901234567890"})
    void 앱과_같은_초기_이름으로_알을_만든다(String nickname, String expected) {
        when(userService.lockUser(3L)).thenReturn(User.createChild(nickname, null));
        when(characterRepository.findIdsByUserIdForUpdate(3L)).thenReturn(List.of());

        initializer.initialize(3L);

        var saved = ArgumentCaptor.forClass(Character.class);
        var ordered = inOrder(userService, characterRepository);
        ordered.verify(userService).lockUser(3L);
        ordered.verify(characterRepository).findIdsByUserIdForUpdate(3L);
        ordered.verify(characterRepository).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo(expected);
        assertThat(saved.getValue().getUserId()).isEqualTo(3L);
        assertThat(saved.getValue().getExp()).isZero();
        assertThat(saved.getValue().getGrowthStage()).isEqualTo(GrowthStage.EGG);
        assertThat(saved.getValue().getHatchedAt()).isNull();
    }

    @Test
    void 이미_있는_캐릭터의_이름과_성장을_보존한다() {
        Character existing = Character.create(3L, "사용자가 정한 이름");
        LocalDateTime hatchedAt = LocalDateTime.of(2026, 1, 1, 0, 0);
        existing.applyGrowth(300, GrowthStage.JUVENILE, hatchedAt);
        when(userService.lockUser(3L)).thenReturn(User.createChild("바뀐 프로필", null));
        when(characterRepository.findIdsByUserIdForUpdate(3L)).thenReturn(List.of(7L));

        initializer.initialize(3L);
        initializer.initialize(3L);

        verify(characterRepository, never()).save(any());
        assertThat(existing.getName()).isEqualTo("사용자가 정한 이름");
        assertThat(existing.getExp()).isEqualTo(300);
        assertThat(existing.getGrowthStage()).isEqualTo(GrowthStage.JUVENILE);
        assertThat(existing.getHatchedAt()).isEqualTo(hatchedAt);
    }
}
