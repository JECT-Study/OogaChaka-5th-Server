package com.ject.oogachaka.character.config;

import com.ject.oogachaka.character.enums.GrowthStage;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 경험치 임계값과 미션 1회 지급량. 숫자는 기획 확정 전 기본값이며, 캐릭터가 생기기 전에만 설정으로 바꾼다.
 * 임계값은 해당 단계에 들어가는 누적 경험치다. EGG는 0이다.
 * 생긴 뒤에 임계값을 올리면 조회는 저장된 단계를 유지하고, 다음 경험치 지급이 {@link #stageOf}로 단계를 다시 정해 내릴 수 있다.
 */
@ConfigurationProperties(prefix = "app.character")
public class CharacterExpProperties {

    private int expPerMission = 50;
    private StageThresholds stageThresholds = new StageThresholds();

    public int getExpPerMission() {
        return expPerMission;
    }

    public void setExpPerMission(int expPerMission) {
        this.expPerMission = expPerMission;
    }

    public StageThresholds getStageThresholds() {
        return stageThresholds;
    }

    public void setStageThresholds(StageThresholds stageThresholds) {
        this.stageThresholds = stageThresholds;
    }

    public void validate() {
        int baby = stageThresholds.getBaby();
        int juvenile = stageThresholds.getJuvenile();
        int adult = stageThresholds.getAdult();
        if (expPerMission <= 0 || baby <= 0 || juvenile <= baby || adult <= juvenile) {
            throw new IllegalStateException(
                "app.character 경험치는 미션 지급량이 1 이상이고 임계값이 0 < baby < juvenile < adult 여야 합니다.");
        }
    }

    public GrowthStage stageOf(int exp) {
        if (exp >= stageThresholds.getAdult()) {
            return GrowthStage.ADULT;
        }
        if (exp >= stageThresholds.getJuvenile()) {
            return GrowthStage.JUVENILE;
        }
        if (exp >= stageThresholds.getBaby()) {
            return GrowthStage.BABY;
        }
        return GrowthStage.EGG;
    }

    public int stageStart(GrowthStage stage) {
        return switch (stage) {
            case EGG -> 0;
            case BABY -> stageThresholds.getBaby();
            case JUVENILE -> stageThresholds.getJuvenile();
            case ADULT -> stageThresholds.getAdult();
        };
    }

    /** 최종 단계는 null이다. */
    public Integer nextStageExp(GrowthStage stage) {
        return switch (stage) {
            case EGG -> stageThresholds.getBaby();
            case BABY -> stageThresholds.getJuvenile();
            case JUVENILE -> stageThresholds.getAdult();
            case ADULT -> null;
        };
    }

    public int progressPercent(int exp, GrowthStage stage) {
        Integer next = nextStageExp(stage);
        if (next == null) {
            return 100;
        }
        int start = stageStart(stage);
        int span = next - start;
        if (span <= 0) {
            return 0;
        }
        long percent = (exp - start) * 100L / span;
        return (int) Math.min(100, Math.max(0, percent));
    }

    public static class StageThresholds {
        private int baby = 100;
        private int juvenile = 250;
        private int adult = 450;

        public int getBaby() {
            return baby;
        }

        public void setBaby(int baby) {
            this.baby = baby;
        }

        public int getJuvenile() {
            return juvenile;
        }

        public void setJuvenile(int juvenile) {
            this.juvenile = juvenile;
        }

        public int getAdult() {
            return adult;
        }

        public void setAdult(int adult) {
            this.adult = adult;
        }
    }
}
