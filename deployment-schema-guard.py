"""미션 스키마 경계를 넘은 배포의 이전 이미지 재기동을 보수적으로 판단한다."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tempfile

CAPABILITY = "mission-policy-v1"
LABEL = "com.oogachaka.mission-schema"


def database_fingerprint(runtime):
    try:
        values = {}
        for line in Path(runtime).read_text().splitlines():
            key, separator, value = line.partition("=")
            if separator:
                values[key.strip()] = value.strip().strip("\"'")
        datasource = values.get("SPRING_DATASOURCE_URL")
        flyway = values.get("SPRING_FLYWAY_URL", datasource)
        if not datasource or not flyway:
            return None
        return hashlib.sha256(json.dumps([datasource, flyway]).encode()).hexdigest()
    except (OSError, UnicodeError):
        return None


def read_state(path):
    try:
        path = Path(path)
        info = path.lstat()
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.geteuid() or info.st_mode & 0o077:
            return None
        state = json.loads(path.read_text())
        if not isinstance(state, dict) or state.get("format") != 1:
            return None
        return state
    except (OSError, ValueError):
        return None


def mark_start(path, runtime):
    path = Path(path)
    state = read_state(path)
    if path.exists() and (state is None or state.get("epoch") not in ("pre-v13", CAPABILITY)):
        raise ValueError("스키마 상태를 확인할 수 없어 새 앱 기동을 차단합니다.")
    record = {"format": 1, "epoch": CAPABILITY, "databaseFingerprint": database_fingerprint(runtime)}
    # 파일과 디렉터리를 동기화한 뒤에만 앱 기동을 허용한다. 복귀 때 이 표식을 지우거나 낮추지 않는다.
    descriptor, temporary = tempfile.mkstemp(prefix=".schema-state-", dir=path.parent)
    try:
        with os.fdopen(descriptor, "w") as stream:
            os.fchmod(stream.fileno(), 0o600)
            json.dump(record, stream)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, path)
        directory = os.open(path.parent, os.O_RDONLY | os.O_DIRECTORY)
        try:
            os.fsync(directory)
        finally:
            os.close(directory)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)


def rollback_allowed(path, runtime, previous_runtime, image):
    state = read_state(path)
    current = database_fingerprint(runtime)
    previous = database_fingerprint(previous_runtime)
    # 사전에 DB 대조로 증명해 보관한 기준만 인정한다. 파일 부재를 이관 전으로 해석하지 않는다.
    if (state and state.get("epoch") == "pre-v13" and current is not None
            and current == previous == state.get("databaseFingerprint")):
        return True
    if state and state.get("epoch") not in ("pre-v13", CAPABILITY):
        return False
    # 검사한 이미지와 실제 재기동할 이미지가 달라지지 않도록 가변 태그를 허용하지 않는다.
    if not re.fullmatch(r"(?:sha256:[0-9a-f]{64}|[^@\s]+@sha256:[0-9a-f]{64})", image):
        return False
    try:
        result = subprocess.run(["docker", "image", "inspect", "--format",
                                 '{{index .Config.Labels "' + LABEL + '"}}', image],
                                capture_output=True, text=True, timeout=15, check=False)
        return result.returncode == 0 and result.stdout.strip() == CAPABILITY
    except (OSError, subprocess.TimeoutExpired):
        return False


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["mark", "allow-rollback"])
    parser.add_argument("--state", required=True)
    parser.add_argument("--runtime", required=True)
    parser.add_argument("--previous-runtime")
    parser.add_argument("--image", default="")
    args = parser.parse_args()
    try:
        if args.mode == "mark":
            mark_start(args.state, args.runtime)
            return 0
        if args.previous_runtime and rollback_allowed(args.state, args.runtime, args.previous_runtime, args.image):
            return 0
    except (OSError, ValueError):
        pass
    # 연결 정보·파일 내용·공급자 오류는 출력하지 않는다.
    print("[deploy] 스키마 호환성을 확인하지 못해 이전 앱 재기동을 차단합니다.")
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
