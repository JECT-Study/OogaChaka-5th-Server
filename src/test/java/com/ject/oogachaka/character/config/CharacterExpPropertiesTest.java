package com.ject.oogachaka.character.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.character.enums.GrowthStage;
import java.util.HashSet;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

/** 설정으로 둔 4단계 임계값(60/260/600), 진행률, 미션 경험치 범위(8~12)를 검증한다. */
class CharacterExpPropertiesTest {

    private final CharacterExpProperties properties = defaults();

    // 누적 경험치가 다음 임계값에 닿으면 그 단계가 된다. 마지막 단계 이후에도 ADULT다.
    @Test
    void 임계값으로_단계를_정한다() {
        assertThat(properties.stageOf(0)).isEqualTo(GrowthStage.EGG);
        assertThat(properties.stageOf(59)).isEqualTo(GrowthStage.EGG);
        assertThat(properties.stageOf(60)).isEqualTo(GrowthStage.BABY);
        assertThat(properties.stageOf(259)).isEqualTo(GrowthStage.BABY);
        assertThat(properties.stageOf(260)).isEqualTo(GrowthStage.JUVENILE);
        assertThat(properties.stageOf(599)).isEqualTo(GrowthStage.JUVENILE);
        assertThat(properties.stageOf(600)).isEqualTo(GrowthStage.ADULT);
        assertThat(properties.stageOf(900)).isEqualTo(GrowthStage.ADULT);
    }

    // 다음 단계 임계값과 단계 시작값은 확정 기본값(60/260/600)을 따른다.
    @Test
    void 단계별_시작과_다음_임계값은_기본값을_따른다() {
        assertThat(properties.nextStageExp(GrowthStage.EGG)).isEqualTo(60);
        assertThat(properties.nextStageExp(GrowthStage.BABY)).isEqualTo(260);
        assertThat(properties.nextStageExp(GrowthStage.JUVENILE)).isEqualTo(600);
        assertThat(properties.stageStart(GrowthStage.ADULT)).isEqualTo(600);
    }

    // 단계 안에서의 진행률은 0~100이고 최종 단계는 100이다.
    @Test
    void 진행률은_단계_구간으로_계산한다() {
        assertThat(properties.progressPercent(0, GrowthStage.EGG)).isZero();
        assertThat(properties.progressPercent(30, GrowthStage.EGG)).isEqualTo(50);
        assertThat(properties.progressPercent(160, GrowthStage.BABY)).isEqualTo(50);
        assertThat(properties.progressPercent(600, GrowthStage.ADULT)).isEqualTo(100);
    }

    // 최종 단계 이후로 경험치가 더 쌓여도 ADULT이고, 다음 임계값은 없으며 진행률은 100이다.
    @Test
    void 최종_단계_이후에도_성체로_남는다() {
        assertThat(properties.stageOf(900)).isEqualTo(GrowthStage.ADULT);
        assertThat(properties.nextStageExp(GrowthStage.ADULT)).isNull();
        assertThat(properties.progressPercent(900, GrowthStage.ADULT)).isEqualTo(100);
    }

    // 미션 경험치는 8~12 밖으로 나가지 않는다.
    @Test
    void 미션_경험치는_8에서_12_사이다() {
        SplittableRandom random = new SplittableRandom(42);
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            int exp = properties.rollMissionExp(random);
            assertThat(exp).isBetween(8, 12);
            seen.add(exp);
        }
        assertThat(seen).containsExactlyInAnyOrder(8, 9, 10, 11, 12);
    }

    // 난수가 범위의 양끝을 고르면 8과 12가 모두 나온다. 상한은 nextInt(min, max + 1)로 포함한다.
    @Test
    void 난수가_양끝을_고르면_8과_12가_나온다() {
        assertThat(properties.rollMissionExp(lowest())).isEqualTo(8);
        assertThat(properties.rollMissionExp(highest())).isEqualTo(12);
    }

    // min이 1보다 작거나 max가 min보다 작으면 기동 시 설정 오류로 막는다.
    @Test
    void 미션_경험치_범위가_잘못되면_거절한다() {
        CharacterExpProperties zeroMin = defaults();
        zeroMin.setExpPerMissionMin(0);
        assertThatThrownBy(zeroMin::validate).isInstanceOf(IllegalStateException.class);

        CharacterExpProperties inverted = defaults();
        inverted.setExpPerMissionMin(12);
        inverted.setExpPerMissionMax(8);
        assertThatThrownBy(inverted::validate).isInstanceOf(IllegalStateException.class);

        CharacterExpProperties fixed = defaults();
        fixed.setExpPerMissionMin(10);
        fixed.setExpPerMissionMax(10);
        fixed.validate();
        assertThat(fixed.rollMissionExp(highest())).isEqualTo(10);
    }

    // 순서가 뒤집힌 임계값은 기동 시 설정 오류로 막는다.
    @Test
    void 임계값_순서가_아니면_거절한다() {
        properties.getStageThresholds().setJuvenile(60);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);
    }

    /** [origin, bound) 범위에서 항상 가장 작은 값을 고른다. */
    private static RandomGenerator lowest() {
        return new FixedRandom(false);
    }

    /** [origin, bound) 범위에서 항상 가장 큰 값(bound - 1)을 고른다. */
    private static RandomGenerator highest() {
        return new FixedRandom(true);
    }

    private record FixedRandom(boolean highest) implements RandomGenerator {
        @Override
        public long nextLong() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int nextInt(int origin, int bound) {
            return highest ? bound - 1 : origin;
        }
    }

    private static CharacterExpProperties defaults() {
        CharacterExpProperties properties = new CharacterExpProperties();
        properties.validate();
        return properties;
    }
}
