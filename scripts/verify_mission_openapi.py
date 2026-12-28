"""격리 앱에서 저장한 실제 OpenAPI JSON의 미션 정책 계약을 정적으로 대조한다."""

import json
import sys


def verify(document, combined=False):
    schemas = document["components"]["schemas"]
    base = next(path for path in document["paths"] if path.endswith("/v1/missions"))
    paths = document["paths"]
    for suffix, method in [("/policy", "get"), ("/{id}", "patch"), ("/{id}", "delete")]:
        operation = paths[base + suffix][method]
        assert operation["description"], (suffix, "한국어 목적·조건 누락")
        assert operation.get("security"), (suffix, "Bearer 보안 문서 누락")
        assert "200" in operation["responses"], (suffix, "성공 계약 누락")
        content = operation["responses"]["200"]["content"]
        assert any("schema" in media for media in content.values()), (suffix, "실제 응답 스키마 누락")
        assert any(media.get("examples") for media in content.values()), (suffix, "한국어 성공 예시 누락")
        for media in content.values():
            for example in media.get("examples", {}).values():
                value = example.get("value")
                sample = json.loads(value) if isinstance(value, str) else value
                assert {"code", "message", "data"} <= sample.keys()
                if method == "patch":
                    assert set(sample["data"]) == set(schemas["MissionResponse"]["properties"])
                if suffix == "/policy":
                    assert len(sample["data"]["categories"]) == 8
                    assert [row["rewardPoint"] for row in sample["data"]["difficulties"]] == [100, 300, 500]
                if method == "delete":
                    assert sample["data"] is None
    for method in ["patch", "delete"]:
        operation = paths[base + "/{id}"][method]
        assert "첫 인증" in operation["description"]
        assert {"200", "401", "403", "404", "409"} <= operation["responses"].keys()
    create = schemas["MissionCreateRequest"]
    assert {"title", "endDate"} <= set(create.get("required", []))
    assert "rewardPoint" not in create.get("required", [])
    for name in ["MissionCreateRequest", "MissionUpdateRequest", "MissionResponse", "MissionDetailResponse"]:
        assert {"category", "difficulty"} <= schemas[name]["properties"].keys(), name
    for name in ["MissionCompletionRequest", "MissionCompletionUploadRequest"]:
        assert "expectedConditionVersion" in schemas[name]["properties"], name
        assert "expectedConditionVersion" not in schemas[name].get("required", []), name
    assert "conditionVersion" in schemas["MissionDetailResponse"]["properties"]
    assert "difficulty" in schemas["MissionDecisionRequest"]["properties"]
    assert {"categories", "difficulties"} <= schemas["MissionPolicyResponse"]["properties"].keys()

    def enum_values(value):
        if "$ref" in value:
            value = schemas[value["$ref"].rsplit("/", 1)[-1]]
        if "enum" in value:
            return set(value["enum"])
        for option in value.get("oneOf", []) + value.get("anyOf", []):
            values = enum_values(option)
            if values:
                return values
        return set()

    assert enum_values(create["properties"]["category"]) == {
        "STUDY", "READING", "EXERCISE", "HOBBY", "HOUSEWORK", "CARING", "PREPARATION", "OTHER"
    }
    assert enum_values(create["properties"]["difficulty"]) == {"LOW", "MEDIUM", "HIGH"}
    if combined:
        for suffix in ["", "/summary"]:
            content = paths[base + suffix]["get"]["responses"]["200"]["content"]
            assert any("schema" in media for media in content.values()), (suffix, "2차 GET 200 스키마 누락")
            assert any(media.get("examples") for media in content.values()), (suffix, "2차 GET 한국어 예시 누락")
    print("미션 OpenAPI 경로·권한 설명·응답·필수 입력·분류·난이도 계약 대조 통과")


if __name__ == "__main__":
    if len(sys.argv) not in (2, 3) or (len(sys.argv) == 3 and sys.argv[2] != "--combined"):
        raise SystemExit("사용법: python3 scripts/verify_mission_openapi.py <실제 OpenAPI JSON 파일> [--combined]")
    with open(sys.argv[1], encoding="utf-8") as source:
        verify(json.load(source), combined=len(sys.argv) == 3)
