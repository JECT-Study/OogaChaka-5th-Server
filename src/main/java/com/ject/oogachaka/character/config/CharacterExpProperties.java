package com.ject.oogachaka.character.config;

import com.ject.oogachaka.character.enums.GrowthStage;
import java.util.random.RandomGenerator;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 경험치 임계값과 미션 1회 지급 범위. 미션 하나는 min~max(양끝 포함) 중 균등한 정수 경험치를 준다.
 * 임계값은 해당 단계에 들어가는 누적 경험치다. EGG는 0이고 BABY 60, JUVENILE 260, ADULT 600이 최종이다.
 * 평균 10 XP 기준 각 단계까지 약 6/26/60개 미션이다. 하루 3개·주 5일이면 약 한 달에 최종 단계가 된다.
 * 임계값은 캐릭터가 생기기 전에만 설정으로 바꾼다.
 * 생긴 뒤에 임계값을 올리면 조회는 저장된 단계를 유지하고, 다음 경험치 지급이 {@link #stageOf}로 단계를 다시 정해 내릴 수 있다.
 */
@ConfigurationProperties(prefix = "app.character")
public class CharacterExpProperties {

    private int expPerMissionMin = 8;
    private int expPerMissionMax = 12;
    private StageThresholds stageThresholds = new StageThresholds();

    public int getExpPerMissionMin() {
        return expPerMissionMin;
    }

    public void setExpPerMissionMin(int expPerMissionMin) {
        this.expPerMissionMin = expPerMissionMin;
    }

    public int getExpPerMissionMax() {
        return expPerMissionMax;
    }

    public void setExpPerMissionMax(int expPerMissionMax) {
        this.expPerMissionMax = expPerMissionMax;
    }

    /** 미션 1회 경험치를 min~max(양끝 포함)에서 균등하게 뽑는다. nextInt의 bound는 배타적이라 max+1을 넘긴다. */
    public int rollMissionExp(RandomGenerator random) {
        return random.nextInt(expPerMissionMin, expPerMissionMax + 1);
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
        if (expPerMissionMin < 1 || expPerMissionMax < expPerMissionMin || expPerMissionMax == Integer.MAX_VALUE
            || baby <= 0 || juvenile <= baby || adult <= juvenile) {
            throw new IllegalStateException(
                "app.character 경험치는 1 <= 미션 지급 min <= max 이고 임계값이 0 < baby < juvenile < adult 여야 합니다.");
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
        private int baby = 60;
        private int juvenile = 260;
        private int adult = 600;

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
