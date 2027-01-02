package com.ject.oogachaka.character;

import static org.assertj.core.api.Assertions.assertThat;

import com.ject.oogachaka.character.enums.EquipSlot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** DB 없이 초기 소품 시드 SQL의 내용을 검사한다. 실제 실행은 CharacterItemSeedIntegrationTest가 MySQL로 검증한다. */
class CharacterItemSeedMigrationTest {

    private static final String SEED = "db/migration/V13__seed_character_items.sql";
    // is_active(TRUE)와 image_url(NULL)은 패턴에 고정해, 다른 값이면 매칭되지 않아 실패한다.
    private static final Pattern INSERT = Pattern.compile(
        "INSERT INTO character_item \\(`name`, `description`, `image_url`, `price`, `equip_slot`, `is_active`, "
            + "`created_at`, `updated_at`\\)\\s+"
            + "SELECT '([^']+)', '([^']+)', NULL, (\\d+), '([A-Z]+)', TRUE, "
            + "UTC_TIMESTAMP\\(6\\), UTC_TIMESTAMP\\(6\\) FROM DUAL\\s+"
            + "WHERE NOT EXISTS \\(SELECT 1 FROM character_item WHERE `name` = '([^']+)'\\);");

    // 프론트엔드 카탈로그와 같은 소품 5종을 판매 중으로 넣고, 각 INSERT는 같은 이름이 있으면 건너뛴다.
    @Test
    void 소품_5종을_이름_기준으로_한_번만_넣는다() throws IOException {
        String sql = new ClassPathResource(SEED).getContentAsString(StandardCharsets.UTF_8);

        Matcher matcher = INSERT.matcher(sql);
        List<SeedItem> items = new ArrayList<>();
        while (matcher.find()) {
            String name = matcher.group(1);
            assertThat(matcher.group(5)).as("NOT EXISTS 조건의 이름").isEqualTo(name);
            items.add(new SeedItem(name, matcher.group(2), Long.parseLong(matcher.group(3)),
                EquipSlot.valueOf(matcher.group(4))));
        }

        assertThat(items).containsExactly(
            new SeedItem("산타모자", "포근한 겨울 느낌을 더해 주는 빨간 모자예요.", 100, EquipSlot.HEAD),
            new SeedItem("유치원 모자", "노란색 동그란 모자로 귀여움이 두 배가 돼요.", 100, EquipSlot.HEAD),
            new SeedItem("파티 모자", "알록달록 땡땡이 무늬로 기분이 좋아지는 모자예요.", 100, EquipSlot.HEAD),
            new SeedItem("선글라스", "햇빛이 쨍쨍한 날 멋을 내기 좋아요.", 100, EquipSlot.ACCESSORY),
            new SeedItem("꽃 왕관", "봄꽃으로 엮은 향기로운 왕관이에요.", 100, EquipSlot.HEAD));
        assertThat(sql.split("INSERT INTO", -1)).as("검사하지 않은 INSERT가 없어야 한다").hasSize(items.size() + 1);
    }

    // Flyway 버전이 겹치면 배포 시 마이그레이션이 실패하므로 파일 버전은 모두 달라야 한다.
    // V4_1과 V4.1처럼 표기만 다른 같은 버전도 잡도록 Flyway 버전으로 바꿔 비교한다.
    @Test
    void 마이그레이션_버전이_겹치지_않는다() throws IOException {
        Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/V*__*.sql");
        List<MigrationVersion> versions = Arrays.stream(resources)
            .map(Resource::getFilename)
            .map(name -> name.substring(1, name.indexOf("__")))
            .map(MigrationVersion::fromVersion)
            .toList();

        assertThat(versions).contains(MigrationVersion.fromVersion("13")).doesNotHaveDuplicates();
    }

    private record SeedItem(String name, String description, long price, EquipSlot equipSlot) {
    }
}
