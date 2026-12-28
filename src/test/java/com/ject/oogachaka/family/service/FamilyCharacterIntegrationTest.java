package com.ject.oogachaka.family.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

import com.ject.oogachaka.character.repository.CharacterRepository;
import com.ject.oogachaka.family.dto.FamilyCreateRequest;
import com.ject.oogachaka.family.dto.FamilyResponse;
import com.ject.oogachaka.family.enums.FamilyRole;
import com.ject.oogachaka.family.repository.InviteCodeStore;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import com.ject.oogachaka.user.entity.User;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 실제 MySQL에서 가족·자녀·캐릭터의 생성 경계와 서로 다른 가족의 동시 생성을 검증한다. */
class FamilyCharacterIntegrationTest extends MySqlIntegrationTest {

    @Autowired private FamilyService familyService;
    @Autowired private CharacterRepository characterRepository;
    @Autowired private InviteCodeStore inviteCodeStore;

    @Test
    void 서로_다른_가족을_동시에_만들어도_자녀당_캐릭터가_하나_생긴다() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 5; round++) {
                Long firstParent = parent();
                Long secondParent = parent();
                var barrier = new CyclicBarrier(2);
                List<Callable<FamilyResponse>> tasks = List.of(
                    () -> createAfterBarrier(firstParent, barrier),
                    () -> createAfterBarrier(secondParent, barrier));
                var first = executor.submit(tasks.get(0));
                var second = executor.submit(tasks.get(1));

                for (var future : List.of(first, second)) {
                    var family = future.get(30, TimeUnit.SECONDS);
                    Long child = family.members().stream().filter(member -> member.familyRole() == FamilyRole.CHILD)
                        .findFirst().orElseThrow().userId();
                    var character = characterRepository.findFirstByUserIdOrderByIdAsc(child).orElseThrow();
                    assertThat(character.getName()).isEqualTo("자녀");
                    assertThat(character.getExp()).isZero();
                    Integer count = newTransaction().execute(status -> characterRepository.findByUserIdForUpdate(child).size());
                    assertThat(count).isEqualTo(1);
                    assertThat(familyMemberRepository.findByUserId(child).orElseThrow().getConnectedAt()).isNull();
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void 가족_생성_중_실패하면_새_자녀와_캐릭터도_롤백한다() {
        Long parent = parent();
        long usersBefore = userRepository.count();
        long familiesBefore = familyRepository.count();
        long membersBefore = familyMemberRepository.count();
        long charactersBefore = characterRepository.count();
        doThrow(new IllegalStateException("격리 초대코드 저장 실패")).when(inviteCodeStore).issue(anyLong());

        assertThatThrownBy(() -> familyService.createFamily(parent, new FamilyCreateRequest("자녀", null)))
            .isInstanceOf(IllegalStateException.class).hasMessage("격리 초대코드 저장 실패");

        assertThat(userRepository.count()).isEqualTo(usersBefore);
        assertThat(familyRepository.count()).isEqualTo(familiesBefore);
        assertThat(familyMemberRepository.count()).isEqualTo(membersBefore);
        assertThat(characterRepository.count()).isEqualTo(charactersBefore);
        assertThat(familyMemberRepository.findByUserId(parent)).isEmpty();
    }

    private Long parent() {
        return newTransaction().execute(status -> userRepository.save(User.create("부모")).getId());
    }

    private FamilyResponse createAfterBarrier(Long parent, CyclicBarrier barrier) throws Exception {
        barrier.await(30, TimeUnit.SECONDS);
        return familyService.createFamily(parent, new FamilyCreateRequest("자녀", null));
    }
}
