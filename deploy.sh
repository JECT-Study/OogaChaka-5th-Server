#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

IMAGE="${1:?배포할 이미지 주소가 필요합니다}"
# 배포 대상 프로필은 이미지 빌드와 분리해 실행할 때 지정한다.
APP_PROFILE="${APP_PROFILE:-dev}"
case "$APP_PROFILE" in
    dev|prod) ;;
    *) echo "[deploy] APP_PROFILE은 dev 또는 prod여야 합니다." >&2; exit 1 ;;
esac
REGION="ap-northeast-2"
DEV_PARAMETER="/ooga/app/runtime-gwangmin-20261108-01"
PARAMETER="${APP_RUNTIME_PARAMETER:-$DEV_PARAMETER}"
if [ "$APP_PROFILE" = prod ] && { [ -z "${APP_RUNTIME_PARAMETER:-}" ] || [ "$PARAMETER" = "$DEV_PARAMETER" ]; }; then
    echo "[deploy] prod는 별도의 APP_RUNTIME_PARAMETER를 지정해야 합니다." >&2
    exit 1
fi
DEST="/opt/ooga/app"
SOURCE="$(cd "$(dirname "$0")" && pwd)"
APP_CONTAINER="oogachaka-app"
APP_PROJECT="app"
# docker-compose.yml의 상품 사진 볼륨 이름·위치와 같아야 한다.
MARKET_IMAGE_VOLUME="oogachaka-market-images"
MARKET_IMAGE_DIR="/app/data/market-images"
# 롤백 때만 쓰는 Compose 추가 설정. Compose가 docker-compose.yml과 함께 자동으로 읽는다.
MARKET_IMAGE_OVERRIDE="docker-compose.override.yml"
# 실행 설정 백업과 별도로 보존하는 단조로운 미션 스키마 경계다.
MISSION_SCHEMA_STATE="$DEST/.mission-schema-state.json"
MISSION_RESTART_STATE="$DEST/.mission-restart-policy.json"
SCHEMA_GUARD="$SOURCE/deployment-schema-guard.py"

if [ "$EUID" -ne 0 ]; then
    echo "[deploy] 관리자 권한으로 실행해야 합니다." >&2
    exit 1
fi

for command in aws docker curl flock python3; do
    command -v "$command" >/dev/null
done

docker compose version >/dev/null
install -d -m 750 "$DEST"

# Keep the same lock through setup, startup checks and rollback.
exec 9>>"$DEST/.deploy.lock"
if ! flock -n 9; then
    echo "[deploy] 배포 잠금을 얻지 못했습니다. 다른 배포가 실행 중인지 확인하세요." >&2
    exit 1
fi

STAGE="$(mktemp -d "$DEST/.deploy.XXXXXX")"
DEPLOYMENT_ID="${STAGE##*/}"
BACKUP="$STAGE/previous"
mkdir "$BACKUP"

ACTIVATED=0
PRESERVE_BACKUP=0
LEGACY_CONTAINER=""
LEGACY_RUNNING=false
PREVIOUS_RESTART_NAME=""
PREVIOUS_RESTART_RETRIES=""
ROLLBACK_APP_RUNNING_CONFIRMED=0
# 기존 사진이 볼륨에 모두 있을 때만 롤백 컨테이너에 볼륨을 연결한다.
# 복사 전에 실패하면 사진이 기존 컨테이너 안에만 있으므로 그 컨테이너를 그대로 되살린다.
MARKET_IMAGES_IN_VOLUME=0

cleanup() {
    if [ "$PRESERVE_BACKUP" = 1 ]; then
        echo "[deploy] 수동 복구를 위해 백업을 보존합니다: $BACKUP" >&2
    else
        rm -rf "$STAGE"
    fi
}
trap cleanup EXIT

wait_for_app() {
    local mode="${1:-deploy}"
    local successes=0
    local attempt running status legacy_status

    for attempt in $(seq 1 60); do
        running="$(docker inspect \
            --format '{{.State.Running}}' "$APP_CONTAINER" 2>/dev/null || true)"

        status="$(curl --connect-timeout 2 --max-time 3 \
            -s -o /dev/null -w '%{http_code}' \
            http://127.0.0.1:8080/health || true)"

        legacy_status=""
        if [ "$mode" = rollback ] && { [ "$status" = 404 ] || [ "$status" = 401 ]; }; then
            legacy_status="$(curl --connect-timeout 2 --max-time 3 \
                -s -o /dev/null -w '%{http_code}' \
                http://127.0.0.1:8080/ || true)"
        fi

        if [ "$running" = true ] && { [ "$status" = 200 ] || [ "$legacy_status" = 401 ]; }; then
            successes=$((successes + 1))
            if [ "$successes" -ge 3 ]; then
                return 0
            fi
        else
            successes=0
        fi

        sleep 2
    done

    printf '[deploy] 기동 확인 실패 (%s): container_running=%s, /health HTTP=%s, / HTTP=%s\n' \
        "$mode" "${running:-unknown}" "${status:-000}" "${legacy_status:-not-checked}" >&2
    return 1
}

# Authenticate Docker to the ECR registry in the image's region.
login_to_ecr() {
    local registry="$1" region="$2"

    aws ecr get-login-password --region "$region" |
        docker login --username AWS --password-stdin "$registry"
}

# Resolve the restored app image and download it only if it is missing locally.
prepare_rollback_image() {
    local previous_image registry
    previous_image="$(docker compose -p app --project-directory "$DEST" \
        config --images app)" || return 1
    [ -n "$previous_image" ] || return 1

    if docker image inspect "$previous_image" >/dev/null 2>&1; then
        return 0
    fi

    registry="${previous_image%%/*}"
    if [[ "$registry" =~ ^[0-9]{12}\.dkr\.ecr\.([a-z0-9-]+)\.amazonaws\.com(\.cn)?$ ]]; then
        login_to_ecr "$registry" "${BASH_REMATCH[1]}" || return 1
    fi
    docker pull "$previous_image"
}

# Find only the container occupying the app name, including a stopped one.
find_app_container() {
    docker container ls --all --quiet --no-trunc --filter "name=^/${APP_CONTAINER}$"
}

container_owner() {
    docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}/{{index .Config.Labels "com.docker.compose.service"}}' "$1"
}

# 볼륨이 MARKET_IMAGE_DIR에 연결되어 있을 때만 참이다. 다른 경로에 연결되어 있으면 앱이 볼륨의 사진을 읽지 않으므로 복사·옮기기를 건너뛰지 않는다.
has_market_image_volume() {
    [ -n "$(docker inspect --format \
        "{{range .Mounts}}{{if and (eq .Type \"volume\") (eq .Name \"$MARKET_IMAGE_VOLUME\") (eq .Destination \"$MARKET_IMAGE_DIR\")}}mounted{{end}}{{end}}" "$1")" ]
}

# 볼륨 이전 컨테이너가 쓰던 사진 폴더. MARKET_IMAGE_DIR(없으면 ./data/market-images)이고 상대 경로는 작업 폴더 기준이다.
market_image_dir_of() {
    local container="$1" dir workdir
    dir="$(docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$container" |
        sed -n 's/^MARKET_IMAGE_DIR=//p' | tail -n 1)" || return 1
    dir="${dir:-./data/market-images}"
    if [[ "$dir" != /* ]]; then
        workdir="$(docker inspect --format '{{.Config.WorkingDir}}' "$container")" || return 1
        dir="${workdir%/}/${dir#./}"
    fi
    printf '%s\n' "$dir"
}

# Copy market images out of a container that predates the volume. Re-running only merges version-keyed files.
copy_market_images() {
    local container="$1" source
    local archive="$STAGE/market-images.tar" errors="$STAGE/market-images.err"

    if has_market_image_volume "$container"; then
        return 0
    fi

    source="$(market_image_dir_of "$container")"

    # 복사 중 새 파일이 생기지 않도록 먼저 멈춘다. 실패하면 롤백이 기존 컨테이너를 다시 띄운다.
    docker stop "$container" >/dev/null
    if ! docker cp "$container:$source" - > "$archive" 2> "$errors"; then
        if grep -qi 'could not find the file' "$errors"; then
            echo "[deploy] 기존 컨테이너에 상품 사진 폴더가 없어 복사를 건너뜁니다: $source"
            return 0
        fi
        cat "$errors" >&2
        return 1
    fi

    docker run --rm -i --network none --user 0:0 --entrypoint sh \
        -v "$MARKET_IMAGE_VOLUME:$MARKET_IMAGE_DIR" "$IMAGE" -c \
        'tar -x -C "$1" --strip-components=1 && chown -R 10001:10001 "$1"' sh "$MARKET_IMAGE_DIR" < "$archive"
    echo "[deploy] 기존 상품 사진을 볼륨으로 복사했습니다: $source"
}

# 볼륨의 최신 사진을 멈춰 있는 보관 원본의 사진 폴더에 합친다. 볼륨 없이 원본을 되살릴 때만 쓴다.
# 복사 뒤 새 앱이 볼륨에 쓴 구매 스냅샷·교체 사진도 원본에서 읽히게 한다. 파일 키에 버전이 있어 덮어써도 내용이 같다.
sync_market_images_to_legacy() {
    local target archive="$STAGE/market-images-rollback.tar"

    if has_market_image_volume "$LEGACY_CONTAINER"; then
        return 0
    fi
    target="$(market_image_dir_of "$LEGACY_CONTAINER")" || return 1

    # 사진 폴더 아래 항목만 원본 경로 이름으로 묶는다. 상위 폴더 항목을 넣지 않아 원본의 기존 폴더 권한을 바꾸지 않는다.
    docker run --rm --network none --user 0:0 --entrypoint sh \
        -v "$MARKET_IMAGE_VOLUME:$MARKET_IMAGE_DIR:ro" "$IMAGE" -c \
        'cd "$1" && find . | tar -c -f - --no-recursion -T - --transform "s|^\.|${2#/}|"' \
        sh "$MARKET_IMAGE_DIR" "$target" > "$archive" || return 1
    docker cp -a - "$LEGACY_CONTAINER:/" < "$archive" || return 1
    echo "[deploy] 볼륨의 상품 사진을 보관한 기존 컨테이너에 옮겼습니다: $target" >&2
}

# Make a restored Compose config without the volume still read market images from it.
write_market_image_override() {
    cat > "$DEST/$MARKET_IMAGE_OVERRIDE" <<EOF
# deploy.sh 롤백이 만든 파일. 다음 배포가 지운다.
services:
  app:
    environment:
      MARKET_IMAGE_DIR: $MARKET_IMAGE_DIR
    volumes:
      - market-images:$MARKET_IMAGE_DIR
volumes:
  market-images:
    name: $MARKET_IMAGE_VOLUME
    external: true
EOF
}

# Create a copy of the archived container under the app name, adding only the market image volume.
create_legacy_copy_with_volume() {
    local socket="${DOCKER_HOST:-unix:///var/run/docker.sock}"

    # 실행 설정은 Docker API로 그대로 옮기고 사진 폴더와 MARKET_IMAGE_DIR만 바꾼다.
    docker inspect --type container "$LEGACY_CONTAINER" |
        python3 -c '
import json, sys
volume, target = sys.argv[1:]
container = json.load(sys.stdin)[0]
config, host = container["Config"], container["HostConfig"]
config["Image"] = container["Image"]
config["Env"] = [e for e in config.get("Env") or [] if not e.startswith("MARKET_IMAGE_DIR=")]
config["Env"].append("MARKET_IMAGE_DIR=" + target)
host["Binds"] = [b for b in host.get("Binds") or [] if (b.split(":") + [""])[1] != target]
host["Mounts"] = [m for m in host.get("Mounts") or [] if m.get("Target") != target]
host["Mounts"].append({"Type": "volume", "Source": volume, "Target": target})
config["HostConfig"] = host
keys = ("Aliases", "IPAMConfig", "Links", "DriverOpts")
networks = container["NetworkSettings"]["Networks"] or {}
config["NetworkingConfig"] = {"EndpointsConfig": {
    name: {key: network.get(key) for key in keys} for name, network in networks.items()}}
print(json.dumps(config))
' "$MARKET_IMAGE_VOLUME" "$MARKET_IMAGE_DIR" |
        curl -fsS --unix-socket "${socket#unix://}" -H 'Content-Type: application/json' \
            --data-binary @- "http://localhost/containers/create?name=$APP_CONTAINER" >/dev/null
}

# Restore the original container even when the previous deployment has no Compose files.
restore_legacy_container() {
    local current owner result=0
    if [ "$LEGACY_RUNNING" != true ]; then
        echo "[deploy] 이미 정지돼 있던 보관 앱은 자동 복제·재기동하지 않습니다. 원본과 증거를 보존하고 수동 인수하세요." >&2
        return 1
    fi
    current="$(find_app_container)" || return 1

    if [ "$current" != "$LEGACY_CONTAINER" ]; then
        if [ -n "$current" ]; then
            owner="$(container_owner "$current")" || return 1
            [ "$owner" = "$APP_PROJECT/app" ] || return 1
            python3 "$SCHEMA_GUARD" check-managed --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
                --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" \
                --deployment-id "$DEPLOYMENT_ID" --container "$current" || return 1
            docker rm -f "$current" || return 1
        fi

        # 사진이 볼륨에 있으면 볼륨을 연결한 복제본으로 복구하고, 실패하면 보관한 원본으로 되돌린다.
        if [ "$MARKET_IMAGES_IN_VOLUME" = 1 ]; then
            if create_legacy_copy_with_volume; then
                if ! record_restart_container restore || ! rollback_schema_is_compatible; then
                    current="$(find_app_container)" || return 1
                    if [ -n "$current" ] && python3 "$SCHEMA_GUARD" check-managed --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
                        --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" \
                        --deployment-id "$DEPLOYMENT_ID" --container "$current"; then
                        docker rm -f "$current" || true
                    fi
                    echo "[deploy] 복제 복귀의 관계·기동 승인 미확인. 보관 원본은 삭제하지 않습니다." >&2
                    return 1
                fi
                if docker start "$APP_CONTAINER" && confirm_deployment_result restore && wait_for_app rollback; then
                    if [ "$LEGACY_RUNNING" = true ]; then
                        ROLLBACK_APP_RUNNING_CONFIRMED=1
                    fi
                    docker rm "$LEGACY_CONTAINER" ||
                        echo "[deploy] 보관한 기존 컨테이너를 정리하지 못했습니다: $LEGACY_CONTAINER" >&2
                    return 0
                fi
                docker rm -f "$APP_CONTAINER" || return 1
            fi
            # 원본은 볼륨이 없어 복사 뒤 볼륨에 생긴 사진을 못 읽는다. 먼저 옮기고, 성공해도 복구 실패로 알려 백업을 남긴다.
            echo "[deploy] 볼륨을 연결한 복구가 실패해 볼륨의 사진을 옮긴 뒤 보관한 기존 컨테이너로 복구합니다." >&2
            result=1
            if ! sync_market_images_to_legacy; then
                echo "[deploy] 볼륨의 상품 사진을 기존 컨테이너로 옮기지 못했습니다. 복사 뒤 생긴 사진은 볼륨 $MARKET_IMAGE_VOLUME 에만 있습니다." >&2
            fi
        fi
        docker rename "$LEGACY_CONTAINER" "$APP_CONTAINER" || return 1
    fi

    # 이름을 바꾼 뒤이므로 앱 이름으로 시작한다.
    if [ "$LEGACY_RUNNING" = true ]; then
        record_restart_container restore && rollback_schema_is_compatible && docker start "$APP_CONTAINER" && confirm_deployment_result restore && wait_for_app rollback || return 1
        ROLLBACK_APP_RUNNING_CONFIRMED=1
    fi
    return "$result"
}

# 호환성 판정 실패 때 새 앱과 보관 앱 모두 다시 쓰거나 스케줄을 실행하지 않도록 멈춘다.
# 이 앱 배포가 직접 관리하는 컨테이너만 대상으로 삼는다.
stop_schema_incompatible_apps() {
    local current owner container recorded result=0
    current="$(find_app_container)" || result=1
    recorded="$(recorded_managed_ids)" || result=1
    for container in $(printf '%s\n' "$current" "$LEGACY_CONTAINER" "$recorded" | sort -u); do
        [ -n "$container" ] || continue
        if [ "$container" != "$LEGACY_CONTAINER" ]; then
            owner="$(container_owner "$container")" || { result=1; continue; }
            if [ "$owner" != "$APP_PROJECT/app" ] && [ "$owner" != "app/app" ] && [ "$owner" != "ooga-app-migration/app" ]; then
                result=1
                continue
            fi
        fi
        quiesce_schema_container "$container" || result=1
    done
    if [ "$result" = 0 ]; then
        python3 "$SCHEMA_GUARD" check-stopped --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
            --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" \
            --deployment-id "$DEPLOYMENT_ID" || result=1
    fi
    return "$result"
}

# 이 스크립트의 대상 앱을 이관 전에 멈추고 보관 컨테이너의 재시작 정책도 실제 값으로 확인한다.
quiesce_schema_container() {
    local container="$1" result=0
    python3 "$SCHEMA_GUARD" check-managed --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" \
        --deployment-id "$DEPLOYMENT_ID" --container "$container" || return 1
    docker update --restart=no "$container" >/dev/null || result=1
    [ "$(docker inspect --format '{{.HostConfig.RestartPolicy.Name}}' "$container")" = no ] || result=1
    docker stop "$container" >/dev/null || result=1
    [ "$(docker inspect --format '{{.State.Running}} {{.HostConfig.RestartPolicy.Name}}' "$container")" = 'false no' ] || result=1
    return "$result"
}

# 복귀를 허용한 경우에만 원래 정책 이름과 최대 재시도 횟수를 정확히 복원한다.
remember_restart_policy() {
    local record
    record="$(python3 "$SCHEMA_GUARD" prepare-previous --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-preflight.json" \
        --runtime "$STAGE/.env.runtime" --image "$IMAGE" --previous-runtime "$BACKUP/.env.runtime" \
        --previous-project-dir "$BACKUP" --project "$APP_PROJECT" --container "$1" \
        --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID")" || return 1
    if [[ ! "$record" =~ ^(no|always|unless-stopped|on-failure)[[:space:]]([0-9]+)$ ]]; then
        return 1
    fi
    PREVIOUS_RESTART_NAME="${BASH_REMATCH[1]}"
    PREVIOUS_RESTART_RETRIES="${BASH_REMATCH[2]}"
    [ "$PREVIOUS_RESTART_NAME" = on-failure ] || [ "$PREVIOUS_RESTART_RETRIES" = 0 ]
}

finish_restart_policy() {
    local current
    current="$(find_app_container)" || return 1
    python3 "$SCHEMA_GUARD" finish-restart --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID" --container "$current"
}

# 같은 실행에서 실제 확인한 교체만 기록한다. 원본의 정책을 임의의 새 컨테이너에 붙이지 않는다.
record_restart_container() {
    local role="$1" current runtime="$STAGE/.env.runtime"
    current="$(find_app_container)" || return 1
    [ -n "$current" ] || return 0
    if [ "$role" = target ] && [ "$current" != "$LEGACY_CONTAINER" ]; then
        local selected
        selected="$(docker compose -p "$APP_PROJECT" --project-directory "$DEST" ps --all --quiet app)" || return 1
        printf '%s\n' "$selected" | grep -Fx -- "$current" >/dev/null || return 1
    fi
    if [ "$role" = restore ]; then runtime="$BACKUP/.env.runtime"; fi
    python3 "$SCHEMA_GUARD" record-current --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID" \
        --container "$current" --role "$role"
}

restore_restart_policy() {
    local name="${1:-$PREVIOUS_RESTART_NAME}" retries="${2:-$PREVIOUS_RESTART_RETRIES}" policy record current
    if [ "$#" = 0 ]; then
        current="$(find_app_container)" || return 1
        record="$(python3 "$SCHEMA_GUARD" policy-current --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
            --runtime "$DEST/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" \
            --deployment-id "$DEPLOYMENT_ID" --container "$current")" || return 1
        if [[ ! "$record" =~ ^(no|always|unless-stopped|on-failure)[[:space:]]([0-9]+)$ ]]; then return 1; fi
        name="${BASH_REMATCH[1]}"; retries="${BASH_REMATCH[2]}"
    fi
    policy="$name"
    [ -n "$policy" ] || return 0
    if [ "$policy" = on-failure ]; then
        policy="$policy:$retries"
    fi
    docker update --restart="$policy" "$APP_CONTAINER" >/dev/null || return 1
    record="$(docker inspect --format '{{.HostConfig.RestartPolicy.Name}} {{.HostConfig.RestartPolicy.MaximumRetryCount}}' "$APP_CONTAINER")" || return 1
    if [ "$record" = "$name $retries" ]; then
        return 0
    fi
    docker update --restart=no "$APP_CONTAINER" >/dev/null || true
    return 1
}

# 같은 컨테이너를 재사용한 정상 재배포도 Compose가 선언한 정책으로 되돌려 검증한다.
restore_deployment_restart_policy() {
    local record
    record="$(docker compose -p "$APP_PROJECT" --project-directory "$DEST" config --format json |
        python3 -c '
import json, re, sys
value = json.load(sys.stdin)["services"]["app"].get("restart", "no")
if not isinstance(value, str) or not re.fullmatch(r"no|always|unless-stopped|on-failure(?::[0-9]+)?", value):
    sys.exit(1)
name, separator, retries = value.partition(":")
print(name, retries or "0")
')" || return 1
    if [[ ! "$record" =~ ^(no|always|unless-stopped|on-failure)[[:space:]]([0-9]+)$ ]]; then
        return 1
    fi
    restore_restart_policy "${BASH_REMATCH[1]}" "${BASH_REMATCH[2]}"
}

recorded_managed_ids() {
    python3 "$SCHEMA_GUARD" managed-ids --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID"
}

confirm_deployment_result() {
    local role="$1" runtime="$STAGE/.env.runtime" project="$APP_PROJECT" current owner
    if [ "$role" = restore ]; then
        runtime="$BACKUP/.env.runtime"
        current="$(find_app_container)" || return 1
        if [ -n "$LEGACY_CONTAINER" ] && [ -n "$current" ]; then
            owner="$(container_owner "$current")" || return 1
            project="${owner%/app}"
        else
            project=app
        fi
    fi
    python3 "$SCHEMA_GUARD" confirm-result --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID" \
        --project-dir "$DEST" --project "$project" --role "$role"
}

confirm_target_start() {
    local container recorded stopped_count=0
    local -a stopped=()
    local -a options=(--state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" --runtime "$STAGE/.env.runtime"
                      --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID"
                      --project-dir "$DEST" --project "$APP_PROJECT")
    recorded="$(recorded_managed_ids)" || return 1
    for container in $recorded; do
        stopped+=(--stopped-container "$container")
        stopped_count=$((stopped_count + 1))
    done
    if [ "$stopped_count" -gt 0 ]; then options+=("${stopped[@]}"); fi
    python3 "$SCHEMA_GUARD" confirm-start "${options[@]}"

}

audit_schema_database() {
    local mode="${1:-transition}" recorded container
    local -a containers=(--preflight-audit "$STAGE/schema-preflight.json" --deployment-id "$DEPLOYMENT_ID")
    recorded="$(recorded_managed_ids)" || return 1
    for container in $recorded; do containers+=(--stopped-container "$container"); done
    if [ "$mode" = rollback ]; then containers+=(--recovery); fi
    python3 "$SCHEMA_GUARD" audit --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$STAGE/.env.runtime" --project-dir "$STAGE" --project "$APP_PROJECT" --image "$IMAGE" "${containers[@]}"
}

prepare_rollback_source() {
    local previous_image
    if [ -n "$LEGACY_CONTAINER" ]; then
        previous_image="$(docker inspect --format '{{.Image}}' "$LEGACY_CONTAINER")" || return 1
    else
        prepare_rollback_image || return 1
        previous_image="$(docker compose -p app --project-directory "$DEST" config --images app)" || return 1
    fi
    python3 "$SCHEMA_GUARD" check-restore-source --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$STAGE/.env.runtime" --previous-runtime "$DEST/.env.runtime" --image "$previous_image" --target-image "$IMAGE" \
        --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID" || return 1
}

rollback_schema_is_compatible() {
    local previous_image current stopped_count=0
    local -a stopped=()
    prepare_rollback_source || return 1
    if [ -n "$LEGACY_CONTAINER" ]; then
        previous_image="$(docker inspect --format '{{.Image}}' "$LEGACY_CONTAINER")" || return 1
    else
        previous_image="$(docker compose -p app --project-directory "$DEST" config --images app)" || return 1
    fi
    stop_schema_incompatible_apps || return 1
    local recorded container
    recorded="$(recorded_managed_ids)" || return 1
    for container in $recorded; do
        stopped+=(--stopped-container "$container")
        stopped_count=$((stopped_count + 1))
    done
    if [ "$stopped_count" -eq 0 ]; then
        echo "[deploy] 기존 앱의 복귀 정지 목록을 입증하지 못했습니다. 외부 쓰기·스케줄 차단과 수동 확인이 필요합니다." >&2
        return 1
    fi
    audit_schema_database rollback || return 1
    python3 "$SCHEMA_GUARD" allow-rollback --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
        --runtime "$STAGE/.env.runtime" --previous-runtime "$DEST/.env.runtime" --image "$previous_image" --target-image "$IMAGE" \
        --previous-project-dir "$DEST" --project app --deployment-id "$DEPLOYMENT_ID" \
        --preflight-audit "$STAGE/schema-preflight.json" "${stopped[@]}"
}

restore_compose_container() {
    local result=0
    rollback_schema_is_compatible || return 1
    docker compose -p app --project-directory "$DEST" up -d --no-deps --pull never app || result=1
    # up이 실패해도 같은 실행에서 실제 생성된 복귀 컨테이너의 관계를 먼저 보존한다.
    record_restart_container restore || return 1
    [ "$result" = 0 ] && confirm_deployment_result restore && wait_for_app rollback || return 1
    ROLLBACK_APP_RUNNING_CONFIRMED=1
}

rollback() {
    local result="$1"
    trap - ERR
    trap '' INT TERM

    if [ "$ACTIVATED" = 1 ]; then
        PRESERVE_BACKUP=1
        restore_failed=0

        if ! record_restart_container target; then
            if stop_schema_incompatible_apps; then
                echo "[deploy] 교체 관계 미확인. 확인된 관리 앱의 정지 검사와 백업을 유지하고 수동 확인하세요." >&2
            else
                echo "[deploy] 교체 관계와 앱 정지를 입증하지 못했습니다. 외부 쓰기·스케줄 차단과 수동 확인이 필요하며 백업을 보존합니다." >&2
            fi
            exit "$result"
        fi

        echo "[deploy] 실패: 실행 설정을 복원하고 실제 DB·이미지 확인 뒤 재기동 여부를 결정합니다." >&2

        for file in docker-compose.yml "$MARKET_IMAGE_OVERRIDE" .env .env.runtime; do
            if [ -f "$BACKUP/$file" ]; then
                if ! install -m 600 "$BACKUP/$file" "$DEST/$file"; then
                    restore_failed=1
                fi
            else
                if ! rm -f "$DEST/$file"; then
                    restore_failed=1
                fi
            fi
        done

        if [ "$restore_failed" != 0 ] || ! prepare_rollback_source || ! stop_schema_incompatible_apps; then
            stop_schema_incompatible_apps ||
                echo "[deploy] 앱 중지 확인 실패. 외부 차단을 유지하고 수동 복구하세요." >&2
            echo "[deploy] 비호환 또는 미확인 이미지의 복귀를 차단했습니다. 호환 이미지로 수동 복구하세요." >&2
            exit "$result"
        fi

        if [ -n "$LEGACY_CONTAINER" ]; then
            restore_legacy_container || restore_failed=1
        elif [ "$restore_failed" = 0 ] &&
           [ -f "$DEST/docker-compose.yml" ] &&
           [ -f "$DEST/.env" ]; then
            # 이전 설정에 볼륨이 없어도 이미 볼륨으로 옮긴 사진을 같은 위치에서 읽게 한다.
            { { [ "$MARKET_IMAGES_IN_VOLUME" = 0 ] || write_market_image_override; } &&
                restore_compose_container; } || restore_failed=1
        else
            restore_failed=1
        fi

        if [ "$restore_failed" = 0 ] || [ "$ROLLBACK_APP_RUNNING_CONFIRMED" = 1 ]; then
            restore_restart_policy || restore_failed=1
        fi
        if [ "$restore_failed" = 0 ]; then
            finish_restart_policy || restore_failed=1
        fi
        if [ "$restore_failed" = 0 ]; then
            PRESERVE_BACKUP=0
            echo "[deploy] 이전 배포 상태를 복구했습니다." >&2
        else
            echo "[deploy] 이전 배포 복구 실패. 서버에서 확인해 주세요." >&2
            if [ "$ROLLBACK_APP_RUNNING_CONFIRMED" = 1 ]; then
                echo "[deploy] 정상 복귀 앱은 유지합니다. 정책과 기록을 수동 보정하세요. 백업을 보존합니다." >&2
            fi
            if [ "$ROLLBACK_APP_RUNNING_CONFIRMED" != 1 ]; then
                stop_schema_incompatible_apps || echo "[deploy] 복귀 앱 정지 확인 실패. 외부 차단을 유지하세요." >&2
            fi
        fi
    fi

    echo "[deploy] 배포 실패. 서버에서 앱 로그를 확인하세요." >&2
    exit "$result"
}
trap 'rollback "$?"' ERR
trap 'rollback 130' INT
trap 'rollback 143' TERM

echo "[deploy] 실행 설정 준비"
cp "$SOURCE/docker-compose.yml" "$STAGE/docker-compose.yml"
printf 'APP_IMAGE=%s\nAPP_PROFILE=%s\n' "$IMAGE" "$APP_PROFILE" > "$STAGE/.env"

aws ssm get-parameter \
    --name "$PARAMETER" \
    --with-decryption \
    --region "$REGION" \
    --query Parameter.Value \
    --output text > "$STAGE/.env.runtime"

test -s "$STAGE/.env.runtime"
docker compose -p app --project-directory "$STAGE" config -q

echo "[deploy] 이미지 다운로드"
login_to_ecr "${IMAGE%%/*}" "$REGION"
docker pull "$IMAGE"

for file in docker-compose.yml "$MARKET_IMAGE_OVERRIDE" .env .env.runtime; do
    if [ -f "$DEST/$file" ]; then
        cp "$DEST/$file" "$BACKUP/$file"
    fi
done

previous_image_id=""
current_container="$(find_app_container)"
if [ -z "$current_container" ]; then
    current_container="$(python3 "$SCHEMA_GUARD" find-forward-candidate --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-preflight.json" \
        --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE")"
fi
if [ -n "$current_container" ]; then
    previous_image_id="$(docker inspect --format '{{.Image}}' "$current_container")"
    current_owner="$(container_owner "$current_container")"
    if [ "$current_owner" != "$APP_PROJECT/app" ] ||
       [ ! -s "$BACKUP/docker-compose.yml" ] ||
       [ ! -s "$BACKUP/.env" ] ||
       [ ! -s "$BACKUP/.env.runtime" ]; then
        LEGACY_RUNNING="$(docker inspect --format '{{.State.Running}}' "$current_container")"
        LEGACY_CONTAINER="$current_container"

        # Compose finds containers by project and service labels even after a rename.
        if [ "$current_owner" = "$APP_PROJECT/app" ]; then
            APP_PROJECT="ooga-app-migration"
        fi
    fi
fi

# 후보 이미지와 실제 주입 설정으로 읽기 전용 접속·대상·이관 상태까지 기존 앱 변경 전에 확인한다.
python3 "$SCHEMA_GUARD" precheck --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
    --runtime "$STAGE/.env.runtime" --project-dir "$STAGE" --project "$APP_PROJECT" --image "$IMAGE"
# 외부 볼륨은 첫 읽기 전용 compose run도 사용한다. 기존 볼륨은 재생성·삭제하지 않는다.
echo "[deploy] 상품 사진 볼륨 준비"
docker volume create "$MARKET_IMAGE_VOLUME" >/dev/null
python3 "$SCHEMA_GUARD" audit --preflight --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-preflight.json" \
    --runtime "$STAGE/.env.runtime" --project-dir "$STAGE" --project "$APP_PROJECT" --image "$IMAGE" --deployment-id "$DEPLOYMENT_ID"
if [ -n "$current_container" ]; then
    remember_restart_policy "$current_container"
else
    python3 "$SCHEMA_GUARD" prepare-absent --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-preflight.json" \
        --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID" --project "$APP_PROJECT"
fi

layout="$(python3 "$SCHEMA_GUARD" deployment-layout --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-preflight.json" \
    --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" \
    --deployment-id "$DEPLOYMENT_ID" --project "$APP_PROJECT")"
if [[ ! "$layout" =~ ^(forward|normal)[[:space:]](app|ooga-app-migration)$ ]]; then exit 1; fi
APP_PROJECT="${BASH_REMATCH[2]}"
FORWARD_ONLY=false
if [ "${BASH_REMATCH[1]}" = forward ]; then
    FORWARD_ONLY=true
    LEGACY_CONTAINER=""
    LEGACY_RUNNING=false
fi

ACTIVATED=1
PRESERVE_BACKUP=1
# 어떤 앱 기동이나 이관보다 먼저 구버전의 자동 재시작 해제와 정지를 검증한다.
if [ -n "$current_container" ]; then
    quiesce_schema_container "$current_container"
    if [ "$FORWARD_ONLY" = true ] && [ "$(docker inspect --format '{{.Name}}' "$current_container")" != "/$APP_CONTAINER" ]; then
        [ -z "$(find_app_container)" ] || { echo "[deploy] 보관 실패본의 이름 복원 대상이 충돌합니다." >&2; exit 1; }
        docker rename "$current_container" "$APP_CONTAINER"
    fi
fi

for file in docker-compose.yml .env .env.runtime; do
    install -m 600 "$STAGE/$file" "$DEST/$file"
done
# 새 설정에는 볼륨이 있으므로 이전 롤백이 남긴 추가 설정을 쓰지 않는다.
rm -f "$DEST/$MARKET_IMAGE_OVERRIDE"

if [ -n "$LEGACY_CONTAINER" ]; then
    legacy_name="${APP_CONTAINER}.previous-${STAGE##*.}"
    if [ "$LEGACY_RUNNING" = true ]; then
        docker stop "$LEGACY_CONTAINER"
    fi
    docker rename "$LEGACY_CONTAINER" "$legacy_name"
    echo "[deploy] 기존 컨테이너 보관: $legacy_name"
fi

echo "[deploy] 준비한 상품 사진 볼륨에 기존 사진 보존"
if [ -n "$current_container" ]; then
    copy_market_images "$current_container"
fi
MARKET_IMAGES_IN_VOLUME=1

# 계획 작성은 느릴 수 있으므로 최종 감사와 기동 직전 확인보다 앞에 마친다.
python3 "$SCHEMA_GUARD" plan-replacement --state "$MISSION_SCHEMA_STATE" --audit "$STAGE/schema-audit.json" \
    --runtime "$STAGE/.env.runtime" --image "$IMAGE" --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID" \
    --project-dir "$DEST" --project "$APP_PROJECT"
# 신호가 이 직후 도착해도 구버전으로 복귀하지 않도록 기동 전에 영속 표식을 확정한다.
audit_schema_database
python3 "$SCHEMA_GUARD" mark --state "$MISSION_SCHEMA_STATE" --runtime "$STAGE/.env.runtime" \
    --audit "$STAGE/schema-audit.json" --image "$IMAGE"
confirm_target_start
echo "[deploy] 컨테이너 갱신"
docker compose -p "$APP_PROJECT" --project-directory "$DEST" up -d --no-deps app
record_restart_container target
confirm_deployment_result target

echo "[deploy] 기동 확인"
wait_for_app
# 정상 판정 이후 정책 보정 실패로 정상 앱까지 되돌리지 않는다. 보정 전까지 백업은 유지한다.
ACTIVATED=0
if ! restore_deployment_restart_policy; then
    echo "[deploy] 배포 실패: 정상 앱은 유지합니다. 재시작 정책을 수동 확인하세요. 백업을 보존합니다." >&2
    exit 1
fi
# 이번 교체의 정리 대상과 별도로 남은, 기록이 일치하는 보관본만 안내한다. 자동 삭제하지 않는다.
retained_archive_id=""
if [ -z "$LEGACY_CONTAINER" ]; then
    current="$(find_app_container)"
    if ! retained_archive_id="$(python3 "$SCHEMA_GUARD" retained-archive --state "$MISSION_SCHEMA_STATE" \
        --audit "$STAGE/schema-audit.json" --runtime "$STAGE/.env.runtime" --image "$IMAGE" \
        --restart-state "$MISSION_RESTART_STATE" --deployment-id "$DEPLOYMENT_ID" --container "$current")"; then
        echo "[deploy] 배포 실패: 정상 앱은 유지합니다. 잔존 보관본을 수동 확인하고 백업을 보존하세요." >&2
        exit 1
    fi
    if [ -n "$retained_archive_id" ]; then
        if ! install -m 600 "$MISSION_RESTART_STATE" "$BACKUP/restart-policy-evidence.json"; then
            echo "[deploy] 배포 실패: 정상 앱과 정책 기록을 유지합니다. 보관본 근거 보존을 수동 확인하세요." >&2
            exit 1
        fi
        echo "[deploy] 정지 보관본을 자동 삭제하지 않았습니다: $retained_archive_id. 다음 배포 전 기록·이미지·관리·동일 DB·설정을 수동 대조하고 승인 후 조치하세요. 백업을 보존합니다." >&2
    fi
fi
if ! finish_restart_policy; then
    echo "[deploy] 배포 실패: 정상 앱은 유지합니다. 재시작 정책 기록을 수동 확인하세요. 백업을 보존합니다." >&2
    exit 1
fi
if [ -z "$retained_archive_id" ]; then PRESERVE_BACKUP=0; fi
if [ -n "$LEGACY_CONTAINER" ]; then
    if ! docker rm "$LEGACY_CONTAINER"; then
        PRESERVE_BACKUP=1
        echo "[deploy] 보관본 정리 실패. 정상 앱과 백업을 유지하며 다음 배포 전 출처 확인과 승인된 정리가 필요합니다: $legacy_name" >&2
    fi
fi
# 삭제는 워크플로의 별도 시간 제한에서 실행한다. 실제 교체 전 이미지 ID만 전달한다.
if [ -n "${POST_DEPLOY_CONTEXT:-}" ]; then
    if ! printf '%s\n' "$previous_image_id" > "$POST_DEPLOY_CONTEXT"; then
        echo "[deploy] 정리용 이전 이미지 기록 실패. 배포는 성공했습니다." >&2
    fi
fi
echo "[deploy] 기동 확인 완료: $IMAGE"
