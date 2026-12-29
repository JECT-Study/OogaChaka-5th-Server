"""실제 대상 DB의 읽기 전용 감사 없이는 첫 이관과 자동 복귀를 허용하지 않는다."""
import argparse
import calendar
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile
import time
import uuid

CAPABILITY = "mission-policy-v2"
LABEL = "com.oogachaka.mission-schema"


def database_fingerprint(runtime):
    try:
        values = {}
        for line in Path(runtime).read_text().splitlines():
            key, separator, value = line.partition("=")
            if separator:
                values[key.strip()] = value.strip().strip("\"'")
        return connection_fingerprint(values)
    except (OSError, UnicodeError):
        return None


def connection_fingerprint(values):
    values = dict(values)
    keys = ("SPRING_DATASOURCE_URL", "SPRING_DATASOURCE_USERNAME", "SPRING_FLYWAY_URL", "SPRING_FLYWAY_USER")
    values.setdefault("SPRING_FLYWAY_URL", values.get("SPRING_DATASOURCE_URL"))
    if any(not values.get(key) for key in keys):
        return None
    return hashlib.sha256("\0".join(values[key] for key in keys).encode()).hexdigest()


def restart_policy(value):
    if (not isinstance(value, dict) or value.get("Name") not in ("no", "always", "unless-stopped", "on-failure")
            or type(value.get("MaximumRetryCount")) is not int or value["MaximumRetryCount"] < 0
            or (value["Name"] != "on-failure" and value["MaximumRetryCount"] != 0)):
        raise ValueError("원래 재시작 정책 미확인")
    return {"Name": value["Name"], "MaximumRetryCount": value["MaximumRetryCount"]}


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("중복된 읽기 전용 판별 필드")
        result[key] = value
    return result


def timeline_boundary(audit, prior=None):
    return (audit.get("timelineV15") is True or audit.get("timelineV15Possible") is True
            or (prior is not None and prior.get("timelineBoundary") is True))


class RecoveryEvidenceError(ValueError):
    pass


def created_nanos(value):
    match = re.fullmatch(r"([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2})(?:\.([0-9]{1,9}))?(?:Z|\+00:00)", value)
    if not match:
        raise RecoveryEvidenceError("컨테이너 생성 시각 형식 미확인")
    try:
        instant = datetime.datetime.strptime(match.group(1), "%Y-%m-%dT%H:%M:%S")
    except ValueError:
        raise RecoveryEvidenceError("컨테이너 생성 시각 값 미확인")
    return calendar.timegm(instant.timetuple()) * 1_000_000_000 + int((match.group(2) or "").ljust(9, "0"))


def creation_in_range(created, planned, now):
    return all(type(value) is int for value in (created, planned, now)) and planned <= created <= now


def actual_configuration(container):
    owner = docker("inspect", "--format", '{{index .Config.Labels "com.docker.compose.project"}}/{{index .Config.Labels "com.docker.compose.service"}}', container)
    if owner not in ("app/app", "ooga-app-migration/app"):
        raise RecoveryEvidenceError("기존 컨테이너 관리 대상 미확인")
    entries = json.loads(docker("inspect", "--format", "{{json .Config.Env}}", container))
    if not isinstance(entries, list) or not all(isinstance(entry, str) and "=" in entry for entry in entries):
        raise RecoveryEvidenceError("기존 컨테이너 주입 설정 미확인")
    actual = dict(entry.split("=", 1) for entry in entries)
    if len(actual) != len(entries):
        raise RecoveryEvidenceError("기존 컨테이너의 중복 주입 설정 미확인")
    connection_options = {"SPRING_DATASOURCE_URL", "SPRING_DATASOURCE_USERNAME", "SPRING_DATASOURCE_PASSWORD",
                          "SPRING_FLYWAY_URL", "SPRING_FLYWAY_USER", "SPRING_FLYWAY_PASSWORD",
                          "SPRING_FLYWAY_ENABLED", "SPRING_FLYWAY_OUT_OF_ORDER"}
    for key, value in actual.items():
        if value and (key in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "SPRING_APPLICATION_JSON", "APP_LOCAL_CONFIG")
                or key.startswith("SPRING_CONFIG_")
                or ((key.startswith("SPRING_FLYWAY_") or key.startswith("SPRING_DATASOURCE_")) and key not in connection_options)):
            raise RecoveryEvidenceError("기존 컨테이너 대상의 설정 덮어쓰기 미확인")
    if (actual.get("SPRING_FLYWAY_ENABLED", "true").lower() != "true"
            or actual.get("SPRING_FLYWAY_OUT_OF_ORDER", "false").lower() != "false"):
        raise RecoveryEvidenceError("기존 컨테이너 이관 설정 미확인")
    entrypoint = json.loads(docker("inspect", "--format", "{{json .Config.Entrypoint}}", container))
    arguments = json.loads(docker("inspect", "--format", "{{json .Config.Cmd}}", container))
    if entrypoint != ["java", "-jar", "/app/app.jar"] or arguments not in (None, []):
        raise RecoveryEvidenceError("기존 컨테이너 기동 인자의 대상 미확인")
    return connection_fingerprint(actual), owner


def application_scope():
    scoped = set()
    for project in ("app", "ooga-app-migration"):
        scoped.update(docker("container", "ls", "--all", "--quiet", "--no-trunc", "--filter",
                             "label=com.docker.compose.project=" + project,
                             "--filter", "label=com.docker.compose.service=app").splitlines())
    named = set(docker("container", "ls", "--all", "--quiet", "--no-trunc",
                       "--filter", "name=^/oogachaka-app$").splitlines())
    return scoped, named


def verify_preparation_scope(record, runtime, image, current=None):
    if record.get("targetProject") not in ("app", "ooga-app-migration"):
        raise RecoveryEvidenceError("배포 대상 프로젝트 미확인")
    proofs = [record.get(key) for key in ("preparedCurrent", "currentReplacement", "restoreSource")]
    known = {proof["containerId"] for proof in proofs if isinstance(proof, dict) and proof.get("containerId")}
    scoped, named = application_scope()
    if not (scoped | named).issubset(known):
        raise RecoveryEvidenceError("정지 전 범위에 출처 불명의 앱 또는 잔여 보관본이 있음. 정확한 ID·이미지·DB·설정과 승인 후 수동 조치 필요")
    identity = docker("inspect", "--format", "{{.Id}}", current) if current else None
    archived = (record.get("forwardOnly") is True and not named and identity in known
                and docker("inspect", "--format", "{{.Name}}", current).startswith("/oogachaka-app.previous-"))
    if (current and named != {identity} and not archived) or (not current and (named or scoped)):
        raise RecoveryEvidenceError("정지 전 실제 앱과 보관 관계 미확인")
    for container in scoped | named:
        fingerprint, owner = actual_configuration(container)
        actual_image = docker("inspect", "--format", "{{.Image}}", container)
        if (fingerprint != database_fingerprint(runtime) or not trusted_image(actual_image, image)
                or not any(isinstance(proof, dict) and proof.get("containerId") == container
                    and proof.get("imageId") == actual_image and proof.get("owner") == owner
                    and proof.get("configurationFingerprint") == fingerprint
                    and proof.get("databaseFingerprint") == record.get("databaseFingerprint") for proof in proofs)):
            raise RecoveryEvidenceError("정지 전 컨테이너·이미지·DB·설정 근거 불일치")
        if container != identity and docker("inspect", "--format", "{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}", container) != "false no":
            raise RecoveryEvidenceError("정지 전 잔여 보관본의 상태 미확인")


def exact_container_inventory():
    try:
        entries = docker("container", "ls", "--all", "--quiet", "--no-trunc").splitlines()
    except ValueError:
        raise RecoveryEvidenceError("기록된 정확한 컨테이너 조회 실패") from None
    if len(entries) != len(set(entries)) or any(not re.fullmatch("[0-9a-f]{64}", entry) for entry in entries):
        raise RecoveryEvidenceError("기록된 정확한 컨테이너의 존재·부재 조회 미확인")
    return set(entries)


def archived_source(saved, present, runtime, image):
    if not isinstance(saved, dict) or saved.get("kind") != "mission-restart-policy" or not saved.get("lastDeploymentId"):
        raise RecoveryEvidenceError("보관 원본의 이전 실행 기록 미확인")
    source = saved.get("restoreSource")
    current = saved.get("preparedCurrent")
    replacement = saved.get("currentReplacement")
    if not isinstance(source, dict) or not isinstance(current, dict) or not isinstance(replacement, dict):
        raise RecoveryEvidenceError("보관 원본의 이전 관리·교체 근거 미확인")
    identity = source.get("containerId")
    failed = replacement.get("containerId")
    if (not isinstance(identity, str) or not re.fullmatch("[0-9a-f]{64}", identity)
            or not isinstance(failed, str) or not re.fullmatch("[0-9a-f]{64}", failed)
            or identity == failed or failed in present or identity not in present
            or failed != saved.get("containerId") or replacement.get("imageId") != saved.get("imageId")
            or any(source.get(field) != current.get(field) for field in
                   ("containerId", "imageId", "owner", "configurationFingerprint", "databaseFingerprint"))
            or source.get("databaseFingerprint") != saved.get("databaseFingerprint")
            or replacement.get("databaseFingerprint") != saved.get("databaseFingerprint")
            or source.get("configurationFingerprint") != saved.get("configurationFingerprint")
            or replacement.get("configurationFingerprint") != saved.get("configurationFingerprint")):
        raise RecoveryEvidenceError("실패본 부재와 보관 원본의 정확한 대상 근거 불일치")
    fingerprint, owner = actual_configuration(identity)
    if (docker("inspect", "--format", "{{.Id}}", identity) != identity
            or docker("inspect", "--format", "{{.Image}}", identity) != source.get("imageId")
            or not trusted_image(source.get("imageId", ""), image)
            or fingerprint is None or fingerprint != database_fingerprint(runtime)
            or fingerprint != source.get("configurationFingerprint") or owner != source.get("owner")
            or docker("inspect", "--format", "{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}", identity) != "false no"
            or not docker("inspect", "--format", "{{.Name}}", identity).startswith("/oogachaka-app.previous-")):
        raise RecoveryEvidenceError("보관 원본의 이미지·설정·관리·정지 근거 미확인")
    actual_policy = restart_policy(json.loads(docker("inspect", "--format", "{{json .HostConfig.RestartPolicy}}", identity)))
    if actual_policy != {"Name": "no", "MaximumRetryCount": 0}:
        raise RecoveryEvidenceError("보관 원본의 자동 재시작 차단 미확인")
    try:
        restart_policy(source.get("originalPolicy"))
    except ValueError:
        raise RecoveryEvidenceError("보관 원본의 재시작 정책 오류") from None
    return source


def find_forward_candidate(journal_path, runtime, image):
    path = Path(journal_path)
    if not path.exists() and not path.is_symlink(): return ""
    saved = read_state(path)
    if not saved or saved.get("kind") != "mission-restart-policy":
        raise RecoveryEvidenceError("보관된 실패본 기록 미확인")
    proof = saved.get("currentReplacement")
    if proof is None:
        if saved.get("restoreSource") is not None or saved.get("containerId") is not None:
            source, current = saved.get("restoreSource"), saved.get("preparedCurrent")
            identity = saved.get("containerId")
            if ("currentReplacement" not in saved or not isinstance(source, dict) or not isinstance(current, dict)
                    or not isinstance(identity, str) or not re.fullmatch("[0-9a-f]{64}", identity)
                    or source.get("containerId") != identity or current.get("containerId") != identity
                    or source.get("owner") not in ("app/app", "ooga-app-migration/app") or source.get("owner") != current.get("owner")
                    or not re.fullmatch("sha256:[0-9a-f]{64}", str(saved.get("imageId", "")))
                    or any(not re.fullmatch("[0-9a-f]{64}", str(saved.get(field, ""))) for field in ("configurationFingerprint", "databaseFingerprint"))
                    or any(source.get(field) != saved.get(field) or current.get(field) != saved.get(field)
                           for field in ("imageId", "configurationFingerprint", "databaseFingerprint"))):
                raise RecoveryEvidenceError("교체 전 기존 컨테이너의 정확한 대상 근거 미확인")
            if identity in exact_container_inventory():
                raise RecoveryEvidenceError("교체 전 기존 컨테이너의 실제 부재 미확인")
        return ""
    if not isinstance(proof, dict) or not isinstance(proof.get("containerId"), str) or not re.fullmatch("[0-9a-f]{64}", proof["containerId"]):
        raise RecoveryEvidenceError("기록된 실패 컨테이너의 정확한 대상 미확인")
    present = exact_container_inventory()
    identity = proof["containerId"]
    if identity not in present:
        if saved.get("restoreSource") is not None:
            source = saved["restoreSource"]
            if not isinstance(source, dict) or not isinstance(source.get("containerId"), str) or not re.fullmatch("[0-9a-f]{64}", source["containerId"]):
                raise RecoveryEvidenceError("기록된 보관 원본의 정확한 대상 미확인")
            if source["containerId"] in present:
                return archived_source(saved, present, runtime, image)["containerId"]
        elif isinstance(saved.get("forwardArchive"), dict) and saved["forwardArchive"].get("containerId") in present:
            proof = saved["forwardArchive"]
            identity = proof["containerId"]
        else:
            return ""
        if saved.get("restoreSource") is not None: return ""
    if saved.get("restoreSource") is not None:
        raise RecoveryEvidenceError("존재하는 실패본을 전진 전용 보관본으로 확인하지 못함. 정확한 대상 대조와 승인 후 수동 조치 필요")
    fingerprint, owner = actual_configuration(identity)
    if (identity != saved.get("containerId") or proof.get("imageId") != saved.get("imageId")
            or docker("inspect", "--format", "{{.Image}}", identity) != proof.get("imageId")
            or fingerprint != database_fingerprint(runtime) or fingerprint != proof.get("configurationFingerprint")
            or fingerprint != saved.get("configurationFingerprint") or owner != proof.get("owner")
            or proof.get("databaseFingerprint") != saved.get("databaseFingerprint")
            or not trusted_image(proof.get("imageId", ""), image)
            or docker("inspect", "--format", "{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}", identity) != "false no"
            or not docker("inspect", "--format", "{{.Name}}", identity).startswith("/oogachaka-app.previous-")):
        raise RecoveryEvidenceError("보관된 실패본의 관리·교체 출처 미확인")
    # 발견은 조작 허가가 아니다. 같은 실제 DB 감사와 현재 근거의 시각·정책을 다시 검사해야 한다.
    return identity


def deployment_layout(journal_path, deployment_id, project):
    saved = read_state(journal_path)
    if (not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id
            or saved.get("targetProject") not in ("app", "ooga-app-migration")):
        raise RecoveryEvidenceError("현재 실행의 배포 범위 미확인")
    if saved.get("forwardOnly") is True:
        proof = saved.get("preparedCurrent")
        if not isinstance(proof, dict) or proof.get("owner") != saved["targetProject"] + "/app":
            raise RecoveryEvidenceError("전진 실패본의 동일 프로젝트 미확인")
        return "forward " + saved["targetProject"]
    if project != saved["targetProject"]:
        raise RecoveryEvidenceError("준비한 배포 프로젝트 불일치")
    return "normal " + project


def prepare_archived_forward(audit_path, runtime, image, container, journal_path, deployment_id):
    saved = read_state(journal_path)
    audit = read_state(audit_path)
    source = archived_source(saved, exact_container_inventory(), runtime, image)
    if (docker("inspect", "--format", "{{.Id}}", container) != source["containerId"]
            or not audit or audit.get("quiesced") is not False or audit.get("deploymentId") != deployment_id
            or audit.get("image") != image or audit.get("configurationFingerprint") != database_fingerprint(runtime)
            or any(audit.get(field) != saved.get(field) for field in ("databaseFingerprint", "configurationFingerprint"))):
        raise RecoveryEvidenceError("보관 원본 전진의 새 실제 DB 감사 불일치")
    policy = restart_policy(source["originalPolicy"])
    created = created_nanos(docker("inspect", "--format", "{{.Created}}", container))
    confirmed = time.time_ns()
    if not creation_in_range(created, 0, saved.get("preparedAtNanos")) or confirmed < saved["preparedAtNanos"]:
        raise RecoveryEvidenceError("보관 원본 생성과 이전 준비 시점 불일치")
    proof = dict(source, origin="stopped-archive", policy=policy, createdAtNanos=created,
                 confirmedAtNanos=confirmed, sourceContainerId=source["containerId"])
    record = dict(saved, containerId=source["containerId"], imageId=source["imageId"], originalPolicy=policy,
                  lastDeploymentId=deployment_id, preparedAtNanos=confirmed, restoreSource=None,
                  forwardOnly=True, absent=False, forwardArchive=proof, preparedCurrent=dict(proof),
                  targetProject=source["owner"].split("/", 1)[0])
    verify_preparation_scope(record, runtime, image, container)
    write_state(journal_path, record)
    print("[deploy] 정지 보관본의 전진 전용 교체입니다. 기존 앱 자동 복귀는 허용하지 않습니다.", file=sys.stderr)
    return policy


def prepare_stopped_forward(audit_path, runtime, image, container, journal_path, deployment_id):
    saved = read_state(journal_path)
    audit = read_state(audit_path)
    fingerprint, owner = actual_configuration(container)
    replacement = saved.get("currentReplacement") if saved else None
    if (saved and saved.get("forwardOnly") is True and isinstance(saved.get("forwardArchive"), dict)
            and saved["forwardArchive"].get("containerId") == saved.get("containerId")
            and (not isinstance(replacement, dict) or replacement.get("containerId") != saved.get("containerId"))):
        replacement = saved["forwardArchive"]
        if replacement.get("origin") != "stopped-archive":
            raise RecoveryEvidenceError("보관본 전진 근거의 출처 미확인")
    if (not saved or saved.get("kind") != "mission-restart-policy" or not audit
            or audit.get("quiesced") is not False or audit.get("deploymentId") != deployment_id or audit.get("image") != image
            or docker("inspect", "--format", "{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}", container) != "false no"
            or saved.get("containerId") != docker("inspect", "--format", "{{.Id}}", container)
            or saved.get("imageId") != docker("inspect", "--format", "{{.Image}}", container)
            or fingerprint is None or fingerprint != database_fingerprint(runtime)
            or any(saved.get(field) != audit.get(field) for field in ("databaseFingerprint", "configurationFingerprint"))
            or fingerprint != saved.get("configurationFingerprint")
            or not trusted_image(saved.get("imageId", ""), image)
            or not isinstance(replacement, dict)
            or replacement.get("containerId") != saved.get("containerId")
            or replacement.get("imageId") != saved.get("imageId")
            or replacement.get("databaseFingerprint") != saved.get("databaseFingerprint")
            or replacement.get("configurationFingerprint") != fingerprint
            or replacement.get("owner") != owner
            or not isinstance(saved.get("lastDeploymentId"), str) or not saved["lastDeploymentId"]):
        raise RecoveryEvidenceError("복구 설정 부재와 확인된 정지 실패본의 교체 근거 미확인")
    created = created_nanos(docker("inspect", "--format", "{{.Created}}", container))
    confirmed = replacement.get("confirmedAtNanos")
    if (created != replacement.get("createdAtNanos")
            or not creation_in_range(confirmed, created, time.time_ns())
            or (replacement.get("sourceContainerId") != replacement["containerId"]
                and not creation_in_range(created, replacement.get("plannedAtNanos"), confirmed))):
        raise RecoveryEvidenceError("정지 실패본의 직전 생성·교체 시점 미확인")
    policy = restart_policy(saved.get("originalPolicy"))
    if policy != restart_policy(replacement.get("policy")):
        raise RecoveryEvidenceError("정지 실패본 자신의 선언 정책 출처 불일치")
    saved.update(lastDeploymentId=deployment_id, preparedAtNanos=time.time_ns(), restoreSource=None, forwardOnly=True,
                 preparedCurrent=dict(replacement), targetProject=owner.split("/", 1)[0])
    verify_preparation_scope(saved, runtime, image, container)
    write_state(journal_path, saved)
    print("[deploy] 확인된 정지 실패본의 전진 전용 재개입니다. 이전 앱 자동 복귀는 차단합니다.", file=sys.stderr)
    return policy


def prepare_previous(state, audit_path, runtime, image, previous_runtime, previous_dir, project, container, journal_path, deployment_id):
    saved = read_state(journal_path)
    if (saved and isinstance(saved.get("restoreSource"), dict)
            and saved["restoreSource"].get("containerId") == docker("inspect", "--format", "{{.Id}}", container)
            and docker("inspect", "--format", "{{.Name}}", container).startswith("/oogachaka-app.previous-")):
        return prepare_archived_forward(audit_path, runtime, image, container, journal_path, deployment_id)
    # 파일이 다시 생겼어도 확인된 복귀 원본이 없는 정지 실패본을 복귀 원본으로 승격하지 않는다.
    if (saved and saved.get("restoreSource") is None
            and docker("inspect", "--format", "{{.State.Running}}", container) == "false"):
        return prepare_stopped_forward(audit_path, runtime, image, container, journal_path, deployment_id)
    # 기존 컨테이너가 있으면 파일과 실제 주입 설정 및 같은 DB의 읽기 전용 증명이 모두 필요하다.
    for name in ("docker-compose.yml", ".env", ".env.runtime"):
        file = Path(previous_dir)/name
        if not file.is_file() or file.stat().st_size == 0:
            return prepare_stopped_forward(audit_path, runtime, image, container, journal_path, deployment_id)
    fingerprint = database_fingerprint(runtime)
    if fingerprint is None or database_fingerprint(previous_runtime) != fingerprint:
        raise RecoveryEvidenceError("기존 설치와 동일 대상 설정 미확인")
    actual, owner = actual_configuration(container)
    if actual != fingerprint:
        raise RecoveryEvidenceError("보관 설정과 기존 컨테이너 대상 불일치")
    image_id = docker("inspect", "--format", "{{.Image}}", container)
    if not trusted_image(image_id, image):
        raise RecoveryEvidenceError("기존 컨테이너 이미지 출처 미확인")
    first = read_state(audit_path)
    if (not first or first.get("quiesced") is not False or first.get("deploymentId") != deployment_id
            or first.get("image") != image or first.get("configurationFingerprint") != fingerprint):
        raise RecoveryEvidenceError("기존 설치 확인 전 사전 검사 필요")
    # 기존 비밀값은 파일을 더 만들거나 출력하지 않고 기존 백업을 그대로 주입한다.
    old_image = os.environ.get("APP_IMAGE")
    try:
        os.environ["APP_IMAGE"] = image
        proof = audit_database(state, str(Path(audit_path).with_name("previous-schema-audit.json")),
            previous_runtime, previous_dir, project, image, [], preflight=True, deployment_id=deployment_id)
    finally:
        if old_image is None: os.environ.pop("APP_IMAGE", None)
        else: os.environ["APP_IMAGE"] = old_image
    for field in ("databaseFingerprint", "state", "accountV14", "accountV14Possible",
                  "timelineV15", "timelineV15Possible", "missionTimelineCapability", "timelineState", "timelineAbsenceProven"):
        if first.get(field) != proof.get(field):
            raise RecoveryEvidenceError("기존 설치의 실제 DB 복구 근거 불일치")
    identity = {"containerId": docker("inspect", "--format", "{{.Id}}", container),
                "imageId": image_id,
                "databaseFingerprint": proof["databaseFingerprint"], "configurationFingerprint": fingerprint}
    if not identity["containerId"] or not identity["imageId"]:
        raise RecoveryEvidenceError("기존 컨테이너 식별 미확인")
    current = restart_policy(json.loads(docker("inspect", "--format", "{{json .HostConfig.RestartPolicy}}", container)))
    path = Path(journal_path)
    if path.exists() or path.is_symlink():
        saved = read_state(path)
        if (not saved or saved.get("kind") != "mission-restart-policy"
                or any(saved.get(key) != value for key, value in identity.items())):
            raise RecoveryEvidenceError("보존한 원래 정책의 대상 미확인")
        original = restart_policy(saved.get("originalPolicy"))
        if current not in (original, {"Name": "no", "MaximumRetryCount": 0}):
            raise RecoveryEvidenceError("기존 정책의 수동 변경 여부 미확인")
    else:
        original = current
        if current["Name"] == "no":
            compose = json.loads(docker("compose", "-p", project, "--project-directory", previous_dir, "config", "--format", "json"))
            services = compose.get("services", {}) if isinstance(compose, dict) else {}
            app = services.get("app") if isinstance(services, dict) else None
            if not isinstance(app, dict) or app.get("restart", "no") != "no":
                raise RecoveryEvidenceError("기록 없는 임시 no와 원래 정책을 구분할 수 없음")
    source = dict(identity, originalPolicy=original, owner=owner)
    references = docker("compose", "-p", project, "--project-directory", previous_dir, "config", "--images", "app").splitlines()
    if len(references) != 1 or not trusted_image(references[0], image):
        return prepare_stopped_forward(audit_path, runtime, image, container, journal_path, deployment_id)
    restore_image = docker("image", "inspect", "--format", "{{.Id}}", references[0])
    if restore_image != image_id:
        previous_source = saved.get("restoreSource") if path.exists() else None
        if (not isinstance(previous_source, dict) or previous_source.get("imageId") != restore_image
                or previous_source.get("configurationFingerprint") != fingerprint
                or previous_source.get("databaseFingerprint") != proof["databaseFingerprint"]):
            return prepare_stopped_forward(audit_path, runtime, image, container, journal_path, deployment_id)
        source = previous_source
    record = dict(identity, format=2, kind="mission-restart-policy", originalPolicy=original,
                  lastDeploymentId=deployment_id, restoreSource=source, preparedAtNanos=time.time_ns(),
                  currentReplacement=saved.get("currentReplacement") if saved else None,
                  preparedCurrent=dict(identity, owner=owner), targetProject=project)
    verify_preparation_scope(record, runtime, image, container)
    write_state(path, record)
    return original


def prepare_absent(audit_path, runtime, image, journal_path, deployment_id, project="app"):
    audit = read_state(audit_path)
    if (not audit or audit.get("deploymentId") != deployment_id or audit.get("quiesced") is not False
            or audit.get("image") != image or audit.get("configurationFingerprint") != database_fingerprint(runtime)):
        raise RecoveryEvidenceError("기존 앱 부재 경로의 동일 대상 사전 검사 미확인")
    saved = read_state(journal_path)
    if (Path(journal_path).exists() or Path(journal_path).is_symlink()) and (
            not saved or saved.get("kind") != "mission-restart-policy"
            or any(saved.get(field) != audit.get(field) for field in ("databaseFingerprint", "configurationFingerprint"))):
        raise RecoveryEvidenceError("기존 앱 부재 경로의 잔여 정책 대상 미확인")
    record = dict(format=2, kind="mission-restart-policy", lastDeploymentId=deployment_id,
                  databaseFingerprint=audit["databaseFingerprint"], configurationFingerprint=audit["configurationFingerprint"],
                  restoreSource=None, absent=True, preparedAtNanos=time.time_ns(), targetProject=project)
    verify_preparation_scope(record, runtime, image)
    write_state(journal_path, record)


def declared_policy(project_dir, project):
    compose = json.loads(docker("compose", "-p", project, "--project-directory", project_dir, "config", "--format", "json"))
    value = compose["services"]["app"].get("restart", "no")
    if not isinstance(value, str) or not re.fullmatch(r"no|always|unless-stopped|on-failure(?::[0-9]+)?", value):
        raise RecoveryEvidenceError("선언 재시작 정책 미확인")
    name, _, retries = value.partition(":")
    return restart_policy({"Name": name, "MaximumRetryCount": int(retries or "0")})


def plan_replacement(journal_path, deployment_id, image, runtime, project_dir, project):
    saved = read_state(journal_path)
    if not saved or saved.get("lastDeploymentId") != deployment_id or not trusted_image(image, image):
        raise RecoveryEvidenceError("현재 실행의 교체 계획 미확인")
    fingerprint = database_fingerprint(runtime)
    if fingerprint != saved.get("configurationFingerprint"):
        raise RecoveryEvidenceError("교체 계획의 대상 설정 불일치")
    saved["replacement"] = dict(imageId=docker("image", "inspect", "--format", "{{.Id}}", image),
        configurationFingerprint=fingerprint, owner=project + "/app", plannedAtNanos=time.time_ns(),
        policy=declared_policy(project_dir, project))
    write_state(journal_path, saved)


def record_current(journal_path, deployment_id, container, role, runtime):
    saved = read_state(journal_path)
    if not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id:
        raise RecoveryEvidenceError("현재 실행의 컨테이너 교체 근거 미확인")
    identity = docker("inspect", "--format", "{{.Id}}", container)
    fingerprint, owner = actual_configuration(container)
    image_id = docker("inspect", "--format", "{{.Image}}", container)
    if identity == saved.get("containerId"):
        # 재사용·교체 전 중단은 다음 계획의 결과가 아니다. 확인된 현재 근거와 정책을 바꾸지 않는다.
        current = saved.get("currentReplacement")
        if (image_id != saved.get("imageId") or fingerprint != saved.get("configurationFingerprint")
                or fingerprint != database_fingerprint(runtime)
                or (isinstance(current, dict) and owner != current.get("owner"))):
            raise RecoveryEvidenceError("재사용 컨테이너의 기존 이미지·설정·관리 주체 불일치")
        return
    expected = saved.get("replacement") if role == "target" else saved.get("restoreSource")
    if not isinstance(expected, dict):
        raise RecoveryEvidenceError("승인한 컨테이너 교체 관계 부재")
    if (image_id != expected.get("imageId") or fingerprint != expected.get("configurationFingerprint")
            or fingerprint != database_fingerprint(runtime)
            or owner not in (expected.get("owner"), "app/app" if role == "restore" else expected.get("owner"))):
        raise RecoveryEvidenceError("관리 대상·이미지·설정의 교체 관계 불일치")
    created = created_nanos(docker("inspect", "--format", "{{.Created}}", container))
    confirmed = time.time_ns()
    planned = expected.get("plannedAtNanos") if role == "target" else saved.get("preparedAtNanos")
    if identity != expected.get("containerId") and not creation_in_range(created, planned, confirmed):
        raise RecoveryEvidenceError("현재 실행에서 생성된 교체 컨테이너 미확인")
    actual = restart_policy(json.loads(docker("inspect", "--format", "{{json .HostConfig.RestartPolicy}}", container)))
    original = restart_policy(expected["policy"] if role == "target" else expected["originalPolicy"])
    if role == "target" and actual != original:
        raise RecoveryEvidenceError("교체 앱 자신의 선언 정책 미확인")
    # 다음 계획과 별도로 실제 새 컨테이너의 검증을 마친 뒤에만 현재 근거를 갱신한다.
    current = dict(containerId=identity, imageId=image_id, owner=owner,
                   databaseFingerprint=saved["databaseFingerprint"], configurationFingerprint=fingerprint,
                   createdAtNanos=created, confirmedAtNanos=confirmed, plannedAtNanos=planned,
                   sourceContainerId=expected.get("containerId"), deploymentId=deployment_id, policy=original)
    saved.update(containerId=identity, imageId=image_id, configurationFingerprint=fingerprint,
                 originalPolicy=original, absent=False, currentReplacement=current)
    write_state(journal_path, saved)


def require_managed_container(journal_path, deployment_id, container, runtime, target_image):
    saved = read_state(journal_path)
    if not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id:
        raise RecoveryEvidenceError("현재 실행의 관리 근거 미확인")
    identity = docker("inspect", "--format", "{{.Id}}", container)
    image = docker("inspect", "--format", "{{.Image}}", container)
    fingerprint, owner = actual_configuration(container)
    known = [saved.get(field) for field in ("preparedCurrent", "currentReplacement", "restoreSource")]
    if (fingerprint != database_fingerprint(runtime) or not trusted_image(image, target_image)
            or not any(isinstance(proof, dict) and proof.get("containerId") == identity
                and proof.get("imageId") == image and proof.get("configurationFingerprint") == fingerprint
                and proof.get("databaseFingerprint") == saved.get("databaseFingerprint")
                and proof.get("owner") == owner for proof in known)):
        raise RecoveryEvidenceError("이 실행에서 확인한 컨테이너·이미지·대상 근거 불일치")


def managed_container_ids(journal_path, deployment_id):
    saved = read_state(journal_path)
    if not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id:
        raise RecoveryEvidenceError("현재 실행의 관리 목록 미확인")
    known = {proof["containerId"] for field in ("preparedCurrent", "currentReplacement", "restoreSource")
             if isinstance((proof := saved.get(field)), dict) and proof.get("containerId")}
    present = set(docker("container", "ls", "--all", "--quiet", "--no-trunc").splitlines())
    return sorted(known & present)


def check_compose_scope(project_dir, project, stopped_containers):
    selected = set(docker("compose", "-p", project, "--project-directory", project_dir,
                          "ps", "--all", "--quiet", "app").splitlines())
    named = set(docker("container", "ls", "--all", "--quiet", "--no-trunc",
                       "--filter", "name=^/oogachaka-app$").splitlines())
    if not selected.issubset(set(stopped_containers)) or not named.issubset(set(stopped_containers)):
        raise RecoveryEvidenceError("기동 직전 선택 범위에 검증하지 않은 앱이 있음")


def confirm_stopped_scope(journal_path, deployment_id, runtime, image):
    scoped, named = application_scope()
    known = set(managed_container_ids(journal_path, deployment_id))
    if not (scoped | named).issubset(known):
        raise RecoveryEvidenceError("정지 확인 범위에 관리 출처가 불명인 앱이 남아 있음")
    for container in scoped | named:
        require_managed_container(journal_path, deployment_id, container, runtime, image)
    if scoped or named: confirm_stopped(sorted(scoped | named))


def confirm_start(journal_path, deployment_id, audit_path, runtime, image, stopped_containers, project_dir, project):
    saved = read_state(journal_path)
    audit = read_state(audit_path)
    if (not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id or not audit
            or audit.get("deploymentId") != deployment_id
            or audit.get("stoppedContainers") != sorted(stopped_containers)):
        raise RecoveryEvidenceError("기동 직전 현재 실행과 정지 대상 근거 미확인")
    check_compose_scope(project_dir, project, stopped_containers)
    if stopped_containers:
        for container in stopped_containers:
            require_managed_container(journal_path, deployment_id, container, runtime, image)
        confirm_stopped(stopped_containers)
    else:
        if saved.get("absent") is not True or saved.get("preparedCurrent") is not None:
            raise RecoveryEvidenceError("기존 앱 부재 근거 없이 빈 정지 목록을 허용할 수 없음")
        if docker("container", "ls", "--all", "--quiet", "--no-trunc", "--filter", "name=^/oogachaka-app$"):
            raise RecoveryEvidenceError("빈 설치 검사 이후 앱이 생겨 기동을 중단함")
    # 느릴 수 있는 조회가 모두 끝난 뒤 검사 시작 시각부터의 유효성을 마지막으로 확인한다.
    checked_audit(audit_path, runtime, image)


def confirm_result(journal_path, deployment_id, runtime, image, project_dir, project, role):
    saved = read_state(journal_path)
    if not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id:
        raise RecoveryEvidenceError("기동 결과의 실행 근거 미확인")
    ids = docker("compose", "-p", project, "--project-directory", project_dir,
                 "ps", "--all", "--quiet", "app").splitlines()
    if not ids or len(set(ids)) != len(ids):
        raise RecoveryEvidenceError("기동 결과에 예상 앱이 없거나 식별자가 중복됨")
    named = [container for container in ids
             if docker("inspect", "--format", "{{.Name}}", container) == "/oogachaka-app"]
    if len(named) != 1:
        raise RecoveryEvidenceError("예상 앱 이름의 단일 실행을 입증하지 못함")
    expected = saved.get("replacement") if role == "target" else saved.get("restoreSource")
    fingerprint, owner = actual_configuration(named[0])
    if (not isinstance(expected, dict) or fingerprint != database_fingerprint(runtime)
            or fingerprint != expected.get("configurationFingerprint")
            or docker("inspect", "--format", "{{.Image}}", named[0]) != expected.get("imageId")
            or owner not in (expected.get("owner"), "app/app" if role == "restore" else expected.get("owner"))):
        raise RecoveryEvidenceError("기동 결과가 승인한 앱·이미지·설정과 다름")
    others = set(ids) | set(managed_container_ids(journal_path, deployment_id))
    for container in others:
        if container != named[0]:
            # 다른 이름·라벨만으로 조작하지 않는다. 이 실행의 근거가 있어도 다중 기동은 실패다.
            require_managed_container(journal_path, deployment_id, container, runtime, image)
            if docker("inspect", "--format", "{{.State.Running}}", container) != "false":
                raise RecoveryEvidenceError("관리 앱의 다중 실행을 감지함")
    if docker("inspect", "--format", "{{.State.Running}}", named[0]) != "true":
        raise RecoveryEvidenceError("예상 앱이 실행 상태가 아님")
    record_current(journal_path, deployment_id, named[0], role, runtime)


def current_policy(journal_path, deployment_id, container):
    saved = read_state(journal_path)
    if (not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id
            or saved.get("containerId") != docker("inspect", "--format", "{{.Id}}", container)):
        raise RecoveryEvidenceError("복귀 정책의 실제 컨테이너 미확인")
    return restart_policy(saved.get("originalPolicy"))


def require_restore_source(journal_path, deployment_id, image, target_image, previous_runtime):
    saved = read_state(journal_path)
    source = saved.get("restoreSource") if saved else None
    if (not saved or saved.get("kind") != "mission-restart-policy"
            or saved.get("lastDeploymentId") != deployment_id or not isinstance(source, dict)
            or not trusted_image(image, target_image)
            or source.get("imageId") != docker("image", "inspect", "--format", "{{.Id}}", image)
            or source.get("configurationFingerprint") != database_fingerprint(previous_runtime)
            or source.get("databaseFingerprint") != saved.get("databaseFingerprint")):
        raise RecoveryEvidenceError("기동 전 확인한 복귀 원본의 이미지·설정·DB 관계 부재")


def retained_archive(journal_path, deployment_id, container, runtime, image):
    saved = read_state(journal_path)
    if (not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id
            or saved.get("containerId") != docker("inspect", "--format", "{{.Id}}", container)):
        raise RecoveryEvidenceError("정상 앱과 잔존 보관본의 실행 근거 미확인")
    source = saved.get("restoreSource")
    if source is None: return ""
    if not isinstance(source, dict) or not isinstance(source.get("containerId"), str) or not re.fullmatch("[0-9a-f]{64}", source["containerId"]):
        raise RecoveryEvidenceError("잔존 보관본의 정확한 대상 미확인")
    identity = source["containerId"]
    if identity == saved["containerId"] or identity not in exact_container_inventory(): return ""
    require_managed_container(journal_path, deployment_id, identity, runtime, image)
    fingerprint, owner = actual_configuration(identity)
    if (source.get("imageId") != docker("inspect", "--format", "{{.Image}}", identity)
            or source.get("configurationFingerprint") != fingerprint or source.get("owner") != owner
            or source.get("databaseFingerprint") != saved.get("databaseFingerprint")
            or not docker("inspect", "--format", "{{.Name}}", identity).startswith("/oogachaka-app.previous-")
            or docker("inspect", "--format", "{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}", identity) != "false no"
            or restart_policy(json.loads(docker("inspect", "--format", "{{json .HostConfig.RestartPolicy}}", identity)))
                != {"Name": "no", "MaximumRetryCount": 0}):
        raise RecoveryEvidenceError("잔존 보관본의 이미지·대상·관리·정지 근거 미확인")
    return identity


def finish_restart(journal_path, deployment_id, container):
    path = Path(journal_path)
    saved = read_state(path)
    if not saved or saved.get("kind") != "mission-restart-policy" or saved.get("lastDeploymentId") != deployment_id:
        raise ValueError("현재 실행의 재시작 정책 기록 미확인")
    if not container or saved.get("containerId") != docker("inspect", "--format", "{{.Id}}", container):
        raise RecoveryEvidenceError("정상 확인한 최종 컨테이너의 정책 기록 미확인")
    path.unlink()
    descriptor = os.open(path.parent, os.O_RDONLY | os.O_DIRECTORY)
    try: os.fsync(descriptor)
    finally: os.close(descriptor)


def read_state(path):
    try:
        path = Path(path)
        info = path.lstat()
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.geteuid() or info.st_mode & 0o077:
            return None
        state = json.loads(path.read_text())
        return state if isinstance(state, dict) and state.get("format") in (1, 2) else None
    except (OSError, ValueError):
        return None


def write_state(path, record):
    path = Path(path)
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


def docker(*args):
    result = subprocess.run(["docker", *args], capture_output=True, text=True, timeout=60, check=False)
    if result.returncode:
        raise ValueError("Docker 조회 또는 읽기 전용 감사 실패")
    return result.stdout.strip()


def immutable(image):
    return re.fullmatch(r"(?:sha256:[0-9a-f]{64}|[^@\s]+@sha256:[0-9a-f]{64})", image) is not None


def trusted_image(image, target_image):
    # 배포 입력은 승인된 파이프라인의 ECR digest여야 한다. 같은 앱 저장소의 실제 RepoDigest도 확인한다.
    if not immutable(image) or "@sha256:" not in target_image:
        return False
    repository = target_image.split("@", 1)[0]
    if not re.fullmatch(r"[0-9]{12}\.dkr\.ecr\.[a-z0-9-]+\.amazonaws\.com(?:\.cn)?/[^@\s]+", repository):
        return False
    identity = docker("image", "inspect", "--format", "{{.Id}}", image)
    if not re.fullmatch(r"sha256:[0-9a-f]{64}", identity):
        return False
    digests = json.loads(docker("image", "inspect", "--format", "{{json .RepoDigests}}", image))
    if not isinstance(digests, list):
        return False
    accepted = [value for value in digests if isinstance(value, str) and value.startswith(repository + "@sha256:") and immutable(value)]
    return bool(accepted) and ("@" not in image or image in accepted)


def compatible(image, target_image):
    return trusted_image(image, target_image) and docker("image", "inspect", "--format", '{{index .Config.Labels "' + LABEL + '"}}', image) == CAPABILITY


def precheck_image(state_path, project_dir, project, image):
    if not compatible(image, image):
        raise ValueError("배포 대상 이미지 식별·호환 미확인")
    if docker("compose", "-p", project, "--project-directory", project_dir, "config", "--images", "app").splitlines() != [image]:
        raise ValueError("배포 대상과 실제 이미지 불일치")
    if Path(state_path).exists() or Path(state_path).is_symlink():
        state = read_state(state_path)
        if (not state or state.get("epoch") not in ("pre-v13", "mission-policy-v1", CAPABILITY)
                or not re.fullmatch("[0-9a-f]{64}", str(state.get("databaseFingerprint", "")))):
            raise ValueError("미상 경계 표식")
        if state["format"] == 2 and (state.get("phase") != "attempted"
                or not isinstance(state.get("accountBoundary"), bool)
                or not re.fullmatch("[0-9a-f]{64}", str(state.get("configurationFingerprint", "")))):
            raise ValueError("불완전한 경계 표식")
        if "timelineBoundary" in state and not isinstance(state["timelineBoundary"], bool):
            raise ValueError("불명 타임라인 경계")


def audit_database(state_path, audit_path, runtime, project_dir, project, image, stopped_containers,
                   preflight=False, preflight_audit=None, deployment_id=None, recovery=False):
    precheck_image(state_path, project_dir, project, image)
    if (preflight or preflight_audit) and not deployment_id:
        raise ValueError("동일 배포 실행 식별 필요")
    if database_fingerprint(runtime) is None:
        raise ValueError("실제 대상 확인이 가능한 명시적 설정 필요")
    compose = ("compose", "-p", project, "--project-directory", project_dir)
    if docker(*compose, "config", "--images", "app").splitlines() != [image]:
        raise ValueError("감사와 앱 이미지 불일치")
    for container in set(stopped_containers):
        if preflight:
            raise ValueError("정지 전 감사에 정지 증명을 혼용할 수 없음")
        if docker("inspect", "--format", "{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}", container) != "false no":
            raise ValueError("구버전 정지 및 자동 재시작 해제 미확인")
    name = "mission-schema-probe-" + uuid.uuid4().hex
    started_at = time.time()
    try:
        output = docker(*compose, "run", "--rm", "--no-deps", "-T", "--name", name, "--entrypoint", "java", "app",
                        "-Dloader.main=com.ject.oogachaka.global.config.MissionSchemaProbeCommand", "-cp", "/app/app.jar",
                        "org.springframework.boot.loader.launch.PropertiesLauncher")
    finally:
        # 감사 프로세스가 중단돼도 이 호출이 만든 읽기 전용 일회성 컨테이너만 정리한다.
        subprocess.run(["docker", "rm", "-f", name], capture_output=True, timeout=15, check=False)
    lines = [line.removeprefix("MISSION_SCHEMA_PROBE=") for line in output.splitlines() if line.startswith("MISSION_SCHEMA_PROBE=")]
    if len(lines) != 1:
        raise ValueError("실제 DB 감사 결과 없음")
    proof = json.loads(lines[0], object_pairs_hook=unique_object)
    if (not isinstance(proof, dict) or proof.get("state") not in ("fresh", "pre-v13", "complete")
            or not re.fullmatch("[0-9a-f]{64}", str(proof.get("databaseFingerprint", "")))
            or not isinstance(proof.get("accountV14"), bool)
            or not isinstance(proof.get("accountV14Possible"), bool)
            or not isinstance(proof.get("timelineV15"), bool)
            or not isinstance(proof.get("timelineV15Possible"), bool)
            or not isinstance(proof.get("timelineAbsenceProven"), bool)
            or (proof.get("timelineV15") is True and proof.get("timelineV15Possible") is not True)
            or proof.get("timelineState") not in ("absent", "pending", "complete")
            or (proof.get("timelineV15") != (proof.get("timelineState") == "complete"))
            or (proof.get("timelineV15Possible") != (proof.get("timelineState") != "absent"))
            or (proof.get("timelineState") == "pending" and proof.get("timelineAbsenceProven") is not True)
            or (proof.get("timelineState") == "complete" and proof.get("timelineAbsenceProven") is not False)
            or proof.get("missionTimelineCapability") not in (None, "mission-text-timeline-v1")
            or proof.get("configurationFingerprint") != database_fingerprint(runtime)):
        raise ValueError("대상 DB와 실행 설정 일치 미확인")
    if timeline_boundary(proof) and proof.get("missionTimelineCapability") != "mission-text-timeline-v1":
        raise ValueError("타임라인 대상 이미지의 실행 기능 미확인")
    prior = read_state(state_path)
    prior_account_unknown = prior is not None and prior.get("accountBoundary") is not False
    if (proof["accountV14"] or proof["accountV14Possible"] or prior_account_unknown) and docker("image", "inspect", "--format",
            '{{index .Config.Labels "com.ject.oogachaka.account-policy"}}', image) != "withdrawal-v1":
        raise ValueError("대상 이미지의 계정 호환 미확인")
    if Path(state_path).exists() or Path(state_path).is_symlink():
        if prior is None or prior.get("epoch") not in ("pre-v13", "mission-policy-v1", CAPABILITY):
            raise ValueError("기존 경계 미확인")
        if proof["state"] != "complete":
            raise ValueError("이전 기동 시도 이후 첫 전환 재시도는 수동 복구 필요")
        if prior.get("databaseFingerprint") != proof["databaseFingerprint"]:
            raise ValueError("기존 경계와 실제 대상 DB 불일치")
        if prior.get("timelineBoundary") is True and proof["timelineV15"] is not True:
            raise ValueError("타임라인 기동 시도 이후 미완료·미확인 상태")
    if preflight_audit:
        # 정지 전 자료는 같은 실행의 비교 전용이다. 기동·복귀 승인을 대신하거나 시간 제한을 공유하지 않는다.
        first = read_state(preflight_audit)
        if (not first or first.get("quiesced") is not False or first.get("image") != image
                or first.get("deploymentId") != deployment_id
                or first.get("configurationFingerprint") != database_fingerprint(runtime)):
            raise ValueError("정지 전 비교 자료의 실행·설정 미확인")
        fields = ("databaseFingerprint", "configurationFingerprint")
        if not (recovery and prior is not None and prior.get("deploymentId") == deployment_id):
            fields += ("state", "accountV14", "accountV14Possible", "timelineV15", "timelineV15Possible",
                       "missionTimelineCapability", "timelineState", "timelineAbsenceProven")
        if any(first.get(field) != proof.get(field) for field in fields):
            raise ValueError("정지 전후 대상 또는 이관 상태 변경")
    record = dict(proof, format=2, issuedAt=started_at, image=image, quiesced=not preflight,
                  deploymentId=deployment_id, stoppedContainers=sorted(set(stopped_containers)))
    write_state(audit_path, record)
    return record


def checked_audit(audit_path, runtime, image):
    audit = read_state(audit_path)
    now = time.time()
    if (not audit or audit.get("format") != 2 or audit.get("image") != image
            or audit.get("configurationFingerprint") != database_fingerprint(runtime)
            or audit.get("quiesced") is not True
            or audit.get("state") not in ("fresh", "pre-v13", "complete")
            or not 0 <= now - audit.get("issuedAt", 0) <= 30):
        raise ValueError("직전 실제 DB 감사 필요")
    return audit


def mark_start(path, runtime, audit_path, image):
    audit = checked_audit(audit_path, runtime, image)
    if (Path(path).exists() or Path(path).is_symlink()) and audit["state"] != "complete":
        raise ValueError("이전 시도가 있는 첫 전환 차단")
    prior = read_state(path)
    if (Path(path).exists() or Path(path).is_symlink()) and prior is None:
        raise ValueError("기동 직전 경계 재확인 실패")
    account_boundary = audit["accountV14"] or audit["accountV14Possible"]
    if prior is not None and prior.get("accountBoundary") is not False:
        account_boundary = True
    write_state(path, dict(audit, epoch=CAPABILITY, phase="attempted", accountBoundary=account_boundary,
                          timelineBoundary=timeline_boundary(audit, prior)))


def confirm_stopped(containers):
    if not containers or len(set(containers)) != len(containers):
        raise ValueError("실제 정지 대상 목록 미확인")
    for container in containers:
        if docker("inspect", "--format", "{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}", container) != "false no":
            raise ValueError("기동 직전 정지·자동 재시작 차단 미확인")


def previous_marker_matches(prior, audit, deployment_id):
    return (isinstance(prior, dict) and prior.get("format") == 2
            and prior.get("epoch") == CAPABILITY and prior.get("phase") == "attempted"
            and prior.get("timelineBoundary") is False and isinstance(prior.get("accountBoundary"), bool)
            and isinstance(deployment_id, str) and bool(re.fullmatch("[A-Za-z0-9._-]+", deployment_id))
            and isinstance(prior.get("deploymentId"), str) and bool(re.fullmatch("[A-Za-z0-9._-]+", prior["deploymentId"]))
            and prior["deploymentId"] != deployment_id
            and isinstance(prior.get("image"), str) and immutable(prior["image"])
            and prior.get("state") in ("fresh", "pre-v13", "complete")
            and bool(re.fullmatch("[0-9a-f]{64}", str(prior.get("databaseFingerprint", ""))))
            and bool(re.fullmatch("[0-9a-f]{64}", str(prior.get("configurationFingerprint", ""))))
            and all(prior.get(field) == audit.get(field)
                    for field in ("databaseFingerprint", "configurationFingerprint")))


def rollback_allowed(path, runtime, previous_runtime, image, audit_path, target_image,
                     previous_dir=None, project=None, stopped_containers=None, preflight_audit=None, deployment_id=None):
    audit = checked_audit(audit_path, runtime, target_image)
    if database_fingerprint(previous_runtime) != database_fingerprint(runtime):
        return False
    if not previous_dir or not project:
        return False
    check_compose_scope(previous_dir, project, stopped_containers or [])
    own_audit = None
    marker_exists = Path(path).exists() or Path(path).is_symlink()
    prior = read_state(path) if marker_exists else None
    if audit.get("timelineV15Possible") is True and audit.get("timelineV15") is False:
        # 현재 기동 표식도 DB 쓰기도 시작되지 않은 경로만 기존 복귀 조건으로 보낸다.
        if ((marker_exists and not previous_marker_matches(prior, audit, deployment_id))
                or audit.get("timelineState") != "pending"
                or audit.get("timelineAbsenceProven") is not True):
            return False
        confirm_stopped(stopped_containers)
        if audit.get("stoppedContainers") != sorted(stopped_containers):
            return False
    if audit["state"] in ("fresh", "pre-v13"):
        confirm_stopped(stopped_containers)
        checked_audit(audit_path, runtime, target_image)
        return not marker_exists
    if audit["state"] != "complete" or not compatible(image, target_image):
        return False
    prior = read_state(path)
    account_required = audit["accountV14"] or (prior is not None and prior.get("accountBoundary") is not False)
    # 기동 뒤 감사가 V14 이전처럼 보여도 영속 경계를 낮추지 않는다. 탈퇴 기능 활성 설정과는 별개다.
    if account_required and docker("image", "inspect", "--format",
            '{{index .Config.Labels "com.ject.oogachaka.account-policy"}}', image) != "withdrawal-v1":
        return False
    if audit.get("timelineV15") is True or (prior is not None and prior.get("timelineBoundary") is True):
        # 적용되거나 기동 경계를 넘은 뒤에는 양쪽 이미지의 완료 판별이 필요하다.
        if audit.get("timelineV15") is not True or not previous_dir or not project:
            return False
        confirm_stopped(stopped_containers)
        if audit.get("stoppedContainers") != sorted(stopped_containers):
            return False
        repository = target_image.split("@", 1)[0]
        candidates = json.loads(docker("image", "inspect", "--format", "{{json .RepoDigests}}", image))
        candidates = [value for value in candidates if isinstance(value, str)
                      and value.startswith(repository + "@sha256:") and immutable(value)]
        if "@" in image:
            candidates = [value for value in candidates if value == image]
        if len(candidates) != 1:
            return False
        previous_image = candidates[0]
        own_audit = str(Path(audit_path).with_name("rollback-image-audit.json"))
        if docker("image", "inspect", "--format", "{{.Id}}", image) != docker("image", "inspect", "--format", "{{.Id}}", previous_image):
            return False
        old_image = os.environ.get("APP_IMAGE")
        try:
            os.environ["APP_IMAGE"] = previous_image
            proof = audit_database(path, str(Path(audit_path).with_name("rollback-image-audit.json")),
                previous_runtime, previous_dir, project, previous_image, stopped_containers,
                deployment_id=deployment_id, recovery=True)
        finally:
            if old_image is None: os.environ.pop("APP_IMAGE", None)
            else: os.environ["APP_IMAGE"] = old_image
        if (proof.get("state") != "complete"
                or any(proof.get(field) != audit.get(field) for field in
                       ("databaseFingerprint", "configurationFingerprint", "accountV14", "timelineV15"))):
            return False
        if (proof.get("timelineV15") is not True or proof.get("timelineV15Possible") is not True
                or proof.get("missionTimelineCapability") != "mission-text-timeline-v1"):
            return False
        if proof.get("stoppedContainers") != sorted(stopped_containers):
            return False
        confirm_stopped(stopped_containers)
        # 두 번째 프로브 지연과 실제 정지 재조회까지 포함한 실사용 직전의 두 유효성을 다시 확인한다.
        checked_audit(audit_path, runtime, target_image)
        checked_audit(str(Path(audit_path).with_name("rollback-image-audit.json")), previous_runtime, previous_image)
    confirm_stopped(stopped_containers)
    checked_audit(audit_path, runtime, target_image)
    if own_audit is not None:
        checked_audit(own_audit, previous_runtime, previous_image)
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["precheck", "audit", "mark", "allow-rollback", "prepare-previous", "prepare-absent",
                                         "plan-replacement", "record-current", "policy-current", "check-restore-source", "check-managed", "managed-ids", "confirm-start", "confirm-result", "find-forward-candidate", "deployment-layout", "check-stopped", "retained-archive", "finish-restart"])
    for field in ["state", "runtime", "audit", "image"]:
        parser.add_argument("--" + field, required=True)
    parser.add_argument("--previous-runtime")
    parser.add_argument("--project-dir")
    parser.add_argument("--project")
    parser.add_argument("--target-image")
    parser.add_argument("--stopped-container", action="append", default=[])
    parser.add_argument("--preflight", action="store_true")
    parser.add_argument("--preflight-audit")
    parser.add_argument("--deployment-id")
    parser.add_argument("--recovery", action="store_true")
    parser.add_argument("--previous-project-dir")
    parser.add_argument("--container")
    parser.add_argument("--restart-state")
    parser.add_argument("--role", choices=["target", "restore"])
    args = parser.parse_args()
    try:
        if (args.mode == "prepare-previous" and args.previous_runtime and args.previous_project_dir
                and args.project and args.container and args.restart_state and args.deployment_id):
            policy = prepare_previous(args.state, args.audit, args.runtime, args.image, args.previous_runtime,
                args.previous_project_dir, args.project, args.container, args.restart_state, args.deployment_id)
            print(policy["Name"], policy["MaximumRetryCount"])
            return 0
        if args.mode == "retained-archive" and args.restart_state and args.deployment_id and args.container:
            print(retained_archive(args.restart_state, args.deployment_id, args.container, args.runtime, args.image))
            return 0
        if args.mode == "finish-restart" and args.restart_state and args.deployment_id:
            finish_restart(args.restart_state, args.deployment_id, args.container)
            return 0
        if args.mode == "prepare-absent" and args.restart_state and args.deployment_id:
            prepare_absent(args.audit, args.runtime, args.image, args.restart_state, args.deployment_id, args.project or "app")
            return 0
        if args.mode == "plan-replacement" and args.restart_state and args.deployment_id and args.project_dir and args.project:
            plan_replacement(args.restart_state, args.deployment_id, args.image, args.runtime, args.project_dir, args.project)
            return 0
        if args.mode == "record-current" and args.restart_state and args.deployment_id and args.container and args.role:
            record_current(args.restart_state, args.deployment_id, args.container, args.role, args.runtime)
            return 0
        if args.mode == "policy-current" and args.restart_state and args.deployment_id and args.container:
            policy = current_policy(args.restart_state, args.deployment_id, args.container)
            print(policy["Name"], policy["MaximumRetryCount"])
            return 0
        if args.mode == "check-restore-source" and args.restart_state and args.deployment_id and args.target_image and args.previous_runtime:
            require_restore_source(args.restart_state, args.deployment_id, args.image, args.target_image, args.previous_runtime)
            return 0
        if args.mode == "managed-ids" and args.restart_state and args.deployment_id:
            print("\n".join(managed_container_ids(args.restart_state, args.deployment_id)))
            return 0
        if args.mode == "check-managed" and args.restart_state and args.deployment_id and args.container:
            require_managed_container(args.restart_state, args.deployment_id, args.container, args.runtime, args.image)
            return 0
        if args.mode == "confirm-start" and args.restart_state and args.deployment_id and args.project_dir and args.project:
            confirm_start(args.restart_state, args.deployment_id, args.audit, args.runtime, args.image,
                          args.stopped_container, args.project_dir, args.project)
            return 0
        if args.mode == "confirm-result" and args.restart_state and args.deployment_id and args.project_dir and args.project and args.role:
            confirm_result(args.restart_state, args.deployment_id, args.runtime, args.image, args.project_dir, args.project, args.role)
            return 0
        if args.mode == "find-forward-candidate" and args.restart_state:
            print(find_forward_candidate(args.restart_state, args.runtime, args.image))
            return 0
        if args.mode == "deployment-layout" and args.restart_state and args.deployment_id and args.project:
            print(deployment_layout(args.restart_state, args.deployment_id, args.project))
            return 0
        if args.mode == "check-stopped" and args.restart_state and args.deployment_id:
            confirm_stopped_scope(args.restart_state, args.deployment_id, args.runtime, args.image)
            return 0
        if args.mode == "precheck" and args.project_dir and args.project:
            precheck_image(args.state, args.project_dir, args.project, args.image)
            return 0
        if args.mode == "audit" and args.project_dir and args.project:
            audit_database(args.state, args.audit, args.runtime, args.project_dir, args.project, args.image,
                           args.stopped_container, args.preflight, args.preflight_audit, args.deployment_id, args.recovery)
            return 0
        if args.mode == "mark":
            mark_start(args.state, args.runtime, args.audit, args.image)
            return 0
        if (args.mode == "allow-rollback" and args.previous_runtime and args.target_image
                and rollback_allowed(args.state, args.runtime, args.previous_runtime, args.image, args.audit, args.target_image,
                                     args.previous_project_dir, args.project, args.stopped_container,
                                     args.preflight_audit, args.deployment_id)):
            return 0
    except RecoveryEvidenceError as failure:
        print("[deploy] " + str(failure), file=sys.stderr)
        return 1
    except (OSError, ValueError, TypeError, KeyError, subprocess.TimeoutExpired):
        pass
    print("[deploy] 실제 대상 DB 또는 안전한 연속 전환을 확인하지 못해 앱 기동·복귀를 차단합니다.", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
