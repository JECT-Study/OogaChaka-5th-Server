package com.ject.oogachaka.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MissionTimelineSchemaInspectionTest {
    // MySQL이 덧붙이는 식 괄호·식별자 인용·문자셋 표기는 제약의 의미를 바꾸지 않는다.
    @Test
    void 표현_형식만_다른_같은_제약은_대조한다() {
        assertThat(canonical("((`sequence_no` > 0))")).isEqualTo(canonical("sequence_no > 0"));
        assertThat(canonical("(`sender_role` in (_ascii'PARENT',_ascii'CHILD'))"))
            .isEqualTo(canonical("sender_role IN ('PARENT', 'CHILD')"));
        assertThat(canonical("((char_length(`text`) between 1 and 1000) and (`history_id` is null))"))
            .isEqualTo(canonical("CHAR_LENGTH(text) BETWEEN 1 AND 1000 AND history_id IS NULL"));
    }

    // 논리 결합 순서·경계·리터럴 대소문자는 괄호를 모두 지우는 방식으로 같다고 처리하지 않는다.
    @Test
    void 제약의_실제_의미가_다르면_같게_정규화하지_않는다() {
        assertThat(canonical("(a=1 AND b=2) OR c=3")).isNotEqualTo(canonical("a=1 AND (b=2 OR c=3)"));
        assertThat(canonical("sequence_no > 0")).isNotEqualTo(canonical("sequence_no >= 0"));
        assertThat(canonical("kind='HISTORY'")).isNotEqualTo(canonical("kind='history'"));
    }

    // 해석하지 못하는 식이나 괄호 누락을 승인 제약으로 간주하지 않는다.
    @Test
    void 미확인_제약_형식은_거절한다() {
        for (String value : new String[] {"", "(a=1", "a + 1 > 0", "a=1; SELECT 1"}) {
            assertThatThrownBy(() -> canonical(value)).isInstanceOf(IllegalStateException.class);
        }
    }

    private String canonical(String value) {
        return MissionTimelineSchemaInspection.canonicalCheck(value);
    }
}
