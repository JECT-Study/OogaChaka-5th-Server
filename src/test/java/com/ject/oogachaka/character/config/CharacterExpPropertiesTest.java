package com.ject.oogachaka.character.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ject.oogachaka.character.enums.GrowthStage;
import org.junit.jupiter.api.Test;

/** 설정으로 둔 4단계 임계값과 진행률을 검증한다. */
class CharacterExpPropertiesTest {

    private final CharacterExpProperties properties = defaults();

    // 누적 경험치가 다음 임계값에 닿으면 그 단계가 된다. 마지막 단계 이후에도 ADULT다.
    @Test
    void 임계값으로_단계를_정한다() {
        assertThat(properties.stageOf(0)).isEqualTo(GrowthStage.EGG);
        assertThat(properties.stageOf(99)).isEqualTo(GrowthStage.EGG);
        assertThat(properties.stageOf(100)).isEqualTo(GrowthStage.BABY);
        assertThat(properties.stageOf(249)).isEqualTo(GrowthStage.BABY);
        assertThat(properties.stageOf(250)).isEqualTo(GrowthStage.JUVENILE);
        assertThat(properties.stageOf(449)).isEqualTo(GrowthStage.JUVENILE);
        assertThat(properties.stageOf(450)).isEqualTo(GrowthStage.ADULT);
        assertThat(properties.stageOf(900)).isEqualTo(GrowthStage.ADULT);
    }

    // 단계 안에서의 진행률은 0~100이고 최종 단계는 100이다.
    @Test
    void 진행률은_단계_구간으로_계산한다() {
        assertThat(properties.progressPercent(0, GrowthStage.EGG)).isZero();
        assertThat(properties.progressPercent(50, GrowthStage.EGG)).isEqualTo(50);
        assertThat(properties.progressPercent(450, GrowthStage.ADULT)).isEqualTo(100);
        assertThat(properties.nextStageExp(GrowthStage.ADULT)).isNull();
    }

    // 순서가 뒤집힌 임계값은 기동 시 설정 오류로 막는다.
    @Test
    void 임계값_순서가_아니면_거절한다() {
        properties.getStageThresholds().setJuvenile(100);
        assertThatThrownBy(properties::validate).isInstanceOf(IllegalStateException.class);
    }

    private static CharacterExpProperties defaults() {
        CharacterExpProperties properties = new CharacterExpProperties();
        properties.validate();
        return properties;
    }
}
