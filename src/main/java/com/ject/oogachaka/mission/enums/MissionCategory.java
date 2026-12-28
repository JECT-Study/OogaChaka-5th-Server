package com.ject.oogachaka.mission.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import io.swagger.v3.oas.annotations.media.Schema;

@Getter
@RequiredArgsConstructor
@Schema(description = "STUDY 공부, READING 독서, EXERCISE 운동, HOBBY 취미, HOUSEWORK 집안일, CARING 돌보기, PREPARATION 준비물, OTHER 기타")
public enum MissionCategory {
    STUDY("공부"), READING("독서"), EXERCISE("운동"), HOBBY("취미"),
    HOUSEWORK("집안일"), CARING("돌보기"), PREPARATION("준비물"), OTHER("기타");

    private final String label;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static MissionCategory parse(Object value) {
        if (value instanceof String code) {
            return valueOf(code);
        }
        throw new IllegalArgumentException("카테고리는 정의된 문자열 코드로 보내야 합니다.");
    }
}
