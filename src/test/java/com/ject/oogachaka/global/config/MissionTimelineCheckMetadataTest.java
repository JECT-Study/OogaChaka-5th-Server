package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 전달된 JDBC 바이트를 같은 입력으로 사용하며 실제 서버에 다시 접속하지 않는 회귀다. */
class MissionTimelineCheckMetadataTest {
    private static final Map<String, String> EXPECTED = Map.of(
        "chk_timeline_counter_sequence", "last_sequence >= 0",
        "chk_timeline_item_sequence", "sequence_no > 0",
        "chk_timeline_item_role", "sender_role IN ('PARENT','CHILD')",
        "chk_timeline_item_kind", "(kind='HISTORY' AND history_id IS NOT NULL AND client_message_id IS NULL AND text IS NULL)"
            + " OR (kind='TEXT' AND history_id IS NULL AND client_message_id IS NOT NULL AND CHAR_LENGTH(client_message_id) BETWEEN 1 AND 64"
            + " AND text IS NOT NULL AND CHAR_LENGTH(text) BETWEEN 1 AND 1000)");

    // 서버 HEX·JDBC getString·getBytes가 일치한 네 식을 고정해 수정 전후에 똑같이 대조한다.
    @ParameterizedTest(name = "{0}")
    @MethodSource("actualChecks")
    void 실제_JDBC_네_제약을_같은_의미로_대조한다(String name, String expression) {
        assertThat(canonical(expression)).isEqualTo(canonical(EXPECTED.get(name)));
    }

    static Stream<Arguments> actualChecks() throws Exception {
        return clauses().entrySet().stream().map(entry -> Arguments.of(entry.getKey(), entry.getValue()));
    }

    private static Map<String, String> clauses() throws Exception {
        Map<String, String> clauses = new LinkedHashMap<>();
        try (var stream = java.util.Objects.requireNonNull(MissionTimelineCheckMetadataTest.class
                .getResourceAsStream("/mission/timeline-check-clauses.tsv"))) {
            for (String line : new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] entry = line.split("\t");
                clauses.put(entry[0], new String(HexFormat.of().parseHex(entry[1]), StandardCharsets.UTF_8));
            }
        }
        return clauses;
    }

    // 검증된 네 리터럴의 쌍 구분 기호 외에는 미지원 이스케이프를 정규화하지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {"kind=_utf8mb4\\'OTHER\\'", "kind=_utf8mb4\\'HISTORY'",
        "kind=_utf8mb4'HISTORY\\'", "kind=_utf8mb4\\'HIST\\ORY\\'", "kind=\\qHISTORY\\q"})
    void 미지원_이스케이프와_짝_불일치는_거절한다(String value) {
        assertThatThrownBy(() -> canonical(value)).isInstanceOf(IllegalStateException.class);
    }

    // 실제 정상 OR 분기는 유지하지만 추가 OR·다른 리터럴·길이·불필요 토큰은 승인 식과 일치하지 않는다.
    @Test
    void 실제_제약의_완화와_변조는_승인하지_않는다() throws Exception {
        String kind = clauses().get("chk_timeline_item_kind");
        for (String modified : new String[] {kind + " OR 1=1", kind.replace("1000", "1001"),
                kind.replace("HISTORY", "OTHER"), kind + " ignored_token"}) {
            boolean same;
            try { same = canonical(modified).equals(canonical(EXPECTED.get("chk_timeline_item_kind"))); }
            catch (IllegalStateException rejected) { same = false; }
            assertThat(same).isFalse();
        }
    }

    private static String canonical(String value) {
        return MissionTimelineSchemaInspection.canonicalCheck(value);
    }
}
