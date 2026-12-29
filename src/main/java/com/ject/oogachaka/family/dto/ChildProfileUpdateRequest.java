package com.ject.oogachaka.family.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 생략한 필드와 명시한 null을 구분한다. 기존 자기 프로필 요청의 null 계약은 변경하지 않는다. */
@Getter
@Schema(description = "자녀 부분 변경. 각 필드는 선택이며 생략하면 유지한다. 명시한 null·공란은 허용하지 않는다.")
public class ChildProfileUpdateRequest {

    // 공백 여부와 줄바꿈 없는 본문을 각각 되돌아가지 않고 훑어 긴 입력도 선형으로 검사한다.
    @Schema(description = "새 자녀 닉네임. 최대 30 UTF-16 단위(이모지는 2단위). 생략은 유지, null·유니코드 공란은 오류", example = "차카", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    @Pattern(regexp = "(?U)(?=\\s*+\\S).*+")
    @Size(max = 30)
    private String nickname;

    @Schema(description = "기존 외부 사진 URL. 생략은 유지, null·빈 문자열은 오류. 삭제·초기화 불가. 파일 업로드에서는 생략",
        example = "https://example.com/child.png", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    @Pattern(regexp = "(?U)(?=\\s*+\\S).*+")
    @Size(max = 2048)
    private String profileImageUrl;

    @JsonSetter(nulls = Nulls.FAIL)
    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setProfileImageUrl(String profileImageUrl) {
        this.profileImageUrl = profileImageUrl;
    }
}
