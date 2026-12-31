package com.ject.oogachaka.character;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.ject.oogachaka.character.entity.CharacterItem;
import com.ject.oogachaka.character.enums.EquipSlot;
import com.ject.oogachaka.character.repository.CharacterItemRepository;
import com.ject.oogachaka.support.MySqlIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * Flyway가 V13 소품 시드를 실제 MySQL에 적용하는지 검증한다.
 * 공유 DB에 다른 테스트가 만든 소품이 있을 수 있으므로 시드 이름으로 한정해 조회한다.
 */
class CharacterItemSeedIntegrationTest extends MySqlIntegrationTest {

    private static final List<String> SEED_NAMES = List.of("산타모자", "유치원 모자", "파티 모자", "선글라스", "꽃 왕관");

    @Autowired
    private CharacterItemRepository characterItemRepository;

    // V13이 성공으로 기록되고, 소품 5종이 엔티티로 읽히며 모두 판매 중·이미지 없음이다.
    @Test
    void Flyway가_소품_5종을_넣는다() {
        Integer applied = new JdbcTemplate(dataSource).queryForObject(
            "select count(*) from flyway_schema_history where version = '13' and success = 1", Integer.class);

        assertThat(applied).isEqualTo(1);
        assertThat(seedItems())
            .extracting(CharacterItem::getName, CharacterItem::getDescription, CharacterItem::getImageUrl,
                CharacterItem::getPrice, CharacterItem::getEquipSlot, CharacterItem::isActive)
            .containsExactlyInAnyOrder(
                tuple("산타모자", "포근한 겨울 느낌을 더해 주는 빨간 모자예요.", null, 100L, EquipSlot.HEAD, true),
                tuple("유치원 모자", "노란색 동그란 모자로 귀여움이 두 배가 돼요.", null, 100L, EquipSlot.HEAD, true),
                tuple("파티 모자", "알록달록 땡땡이 무늬로 기분이 좋아지는 모자예요.", null, 100L, EquipSlot.HEAD, true),
                tuple("선글라스", "햇빛이 쨍쨍한 날 멋을 내기 좋아요.", null, 100L, EquipSlot.ACCESSORY, true),
                tuple("꽃 왕관", "봄꽃으로 엮은 향기로운 왕관이에요.", null, 100L, EquipSlot.HEAD, true));
    }

    // 같은 이름의 소품을 운영에서 수정해 둔 DB에서 시드 SQL을 다시 실행해도 행이 늘거나 값이 바뀌지 않는다.
    // 수정과 재실행을 한 트랜잭션에 묶어 롤백하므로 DB를 공유하는 다른 테스트에는 영향을 주지 않는다.
    @Test
    void 시드를_다시_실행해도_기존_행을_바꾸지_않는다() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        ResourceDatabasePopulator seed = new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V13__seed_character_items.sql"));
        seed.setSqlScriptEncoding("UTF-8");
        List<Map<String, Object>> original = allRows(jdbc);

        newTransaction().executeWithoutResult(status -> {
            status.setRollbackOnly();
            int customized = jdbc.update("""
                update character_item
                set description = '수정한 설명', image_url = 'https://example.com/custom.png', price = 777,
                    equip_slot = 'ACCESSORY', is_active = false,
                    created_at = '2020-01-01 00:00:00', updated_at = '2020-01-02 00:00:00'
                where name = '산타모자'
                """);
            assertThat(customized).isEqualTo(1);
            List<Map<String, Object>> before = allRows(jdbc);
            assertThat(before).isNotEqualTo(original);

            seed.execute(dataSource);

            assertThat(allRows(jdbc)).isEqualTo(before);
        });

        assertThat(allRows(jdbc)).as("롤백으로 원래 상태가 복구되어야 한다").isEqualTo(original);
    }

    /** 영속성 컨텍스트를 거치지 않고 모든 컬럼 값을 읽는다. */
    private List<Map<String, Object>> allRows(JdbcTemplate jdbc) {
        return jdbc.queryForList("select * from character_item order by id");
    }

    private List<CharacterItem> seedItems() {
        return characterItemRepository.findAll().stream()
            .filter(item -> SEED_NAMES.contains(item.getName()))
            .toList();
    }
}
