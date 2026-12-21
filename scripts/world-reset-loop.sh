#!/usr/bin/env bash

# Keep this shell as the container supervisor. Folia runs as its child so a reset request can be
# processed only after Java has exited and released the world's session lock.
set -u
export CC_WORLD_SUPERVISED=1

readonly marker_path="$PWD/.championships-bingo-reset"

if [[ "${1:-}" == "--" ]]; then
    shift
fi
if [[ "$#" -eq 0 ]]; then
    echo "usage: $0 -- <java command and arguments>" >&2
    exit 64
fi

child_pid=""
stop_requested=0

forward_stop() {
    stop_requested=1
    if [[ -n "$child_pid" ]] && kill -0 "$child_pid" 2>/dev/null; then
        kill -TERM "$child_pid" 2>/dev/null || true
    fi
}

trap forward_stop TERM INT HUP

owns_request() {
    local root="$1" receipt="$1/.championships-bingo-retired"
    [[ -d "$root" && ! -L "$root" && -f "$receipt" && ! -L "$receipt" \
        && -f "$marker_path" && ! -L "$marker_path" && "$receipt" -ef "$marker_path" ]]
}

# The supervisor owns retention, including when pruning is disabled.
export CC_BINGO_RETIRED_KEEP="${CC_BINGO_RETIRED_KEEP:-2}"
if [[ ! "$CC_BINGO_RETIRED_KEEP" =~ ^(0|[1-9][0-9]{0,8})$ ]]; then
    echo "[BingoReset] Invalid retired world limit" >&2
    exit 64
fi

verified_standby() {
    local standby="$1"
    [[ -d "$standby" && ! -L "$standby" \
        && -f "$standby/level.dat" && ! -L "$standby/level.dat" \
        && ! -e "$standby/session.lock" && ! -L "$standby/session.lock" \
        && ! -e "$standby/.championships-bingo-retired" && ! -L "$standby/.championships-bingo-retired" ]]
}

install_standby() {
    local world="$1" standby="$1.standby"
    if [[ -e "$world" || -L "$world" || ( ! -e "$standby" && ! -L "$standby" ) ]]; then
        return 0
    fi
    verified_standby "$standby" || return 1
    mv -nT -- "$standby" "$world" || return 1
    [[ ! -e "$standby" && ! -L "$standby" ]] && verified_standby "$world"
}

verified_retired() {
    local root="$1" name="$2" receipt="$1/.championships-bingo-retired"
    local suffix="${root#"$PWD/$name.cc-reset-"}"
    [[ "$suffix" =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ \
        && "$root" == "$PWD/$name.cc-reset-$suffix" \
        && -d "$root" && ! -L "$root" && -f "$receipt" && ! -L "$receipt" ]] || return 1
    printf '1\n%s\n%s\n' "$name" "${root##*/}" | cmp -s -- "$receipt" -
}

prune_retired() {
    local name="$1" root stamp count=0
    (( CC_BINGO_RETIRED_KEEP )) || return 0
    # Newest first. Only verified receipts count toward the limit.
    while IFS= read -r -d '' root; do
        root="${root#* }"
        verified_retired "$root" "$name" || continue
        (( ++count <= CC_BINGO_RETIRED_KEEP )) && continue
        rm -rf --one-file-system -- "$root" || return 1
    done < <(
        for root in "$PWD/$name.cc-reset-"*; do
            verified_retired "$root" "$name" || continue
            stamp=$(stat -c %y -- "$root/.championships-bingo-retired") || continue
            printf '%s %s\0' "${stamp// /_}" "$root"
        done | LC_ALL=C sort -zr
    )
}

process_reset_marker() {
    # A successful read means a NUL or the size limit was reached before EOF.
    local LC_ALL=C payload=""
    local format=$'^1\n([^/[:cntrl:]]+)\n([^/[:cntrl:]]+)\n$'
    local uuid='^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$'
    if IFS= read -r -d '' -n 1025 payload <"$marker_path" || [[ ! "$payload" =~ $format ]]; then
        echo "[BingoReset] Invalid reset marker format" >&2
        return 1
    fi
    local world_name="${BASH_REMATCH[1]}" retired_name="${BASH_REMATCH[2]}"
    local id="${retired_name#"$world_name.cc-reset-"}"
    if [[ "$world_name" == . || "$world_name" == .. || ! "$id" =~ $uuid \
        || "$retired_name" != "$world_name.cc-reset-$id" ]]; then
        echo "[BingoReset] Unsafe world names in reset marker" >&2
        return 1
    fi

    local world="$PWD/$world_name" retired="$PWD/$retired_name"
    if [[ -e "$world" || -L "$world" ]]; then
        if ! owns_request "$world" || [[ -e "$retired" || -L "$retired" ]]; then
            echo "[BingoReset] Unverified source or conflicting destination" >&2
            return 1
        fi
        # Do not overwrite or move inside a directory that appeared during validation.
        mv -nT -- "$world" "$retired" || return 1
    fi

    # Covers both a normal move and a supervisor restart just before unlinking the marker.
    if [[ -e "$world" || -L "$world" ]] || ! owns_request "$retired"; then
        echo "[BingoReset] Unable to verify the retired world" >&2
        return 1
    fi
    local candidate
    for candidate in "$world" "${world}_nether" "${world}_the_end"; do
        if [[ ! -e "$candidate" && ! -L "$candidate" && ( -e "$candidate.standby" || -L "$candidate.standby" ) ]]; then
            verified_standby "$candidate.standby" || return 1
        fi
    done
    rm -- "$marker_path" || return 1
    for candidate in "$world" "${world}_nether" "${world}_the_end"; do
        install_standby "$candidate" || return 1
    done
    prune_retired "$world_name" || return 1
    echo "[BingoReset] Retired $world_name as $retired_name"
}

owns_dimension() {
    local dir="$1" marker="$1/.cc_world_managed"
    [[ ! -L "$dir" && -d "$dir" && ! -L "$marker" && -f "$marker" ]] &&
        printf '%s' "${dir##*/}" | cmp -s -- "$marker" -
}

saved_dimension() {
    local dir="$1" data="$1/data"
    [[ ! -L "$dir/.cc-structure-salt" && -f "$dir/.cc-structure-salt" && ! -L "$dir/level.dat" ]] || return 1
    [[ -f "$dir/level.dat" ]] && return 0
    # 26.3 stores these per dimension instead of writing a second level.dat.
    [[ ! -e "$dir/level.dat" && ! -L "$data" && ! -L "$data/paper" && ! -L "$data/minecraft" \
        && ! -L "$data/paper/metadata.dat" && -f "$data/paper/metadata.dat" \
        && ! -L "$data/minecraft/world_gen_settings.dat" && -f "$data/minecraft/world_gen_settings.dat" ]]
}

clean_generation() {
    local dir="$1" name="${1##*/}" ready="$1/.cc_world_ready" payload="" member
    for member in "$dir" "${dir}_nether" "${dir}_the_end"; do
        owns_dimension "$member" && saved_dimension "$member" || return 1
    done
    [[ ! -L "$ready" && -f "$ready" ]] || return 1
    local format=$'^1\n'"$name"$'\n-?[0-9]{1,20}\n([0-9]{1,9}\n){3}$'
    if IFS= read -r -d '' -n 161 payload <"$ready"; then return 1; fi
    [[ "$payload" =~ $format ]]
}

# Only after the child releases session.lock. Choose the newest complete receipt for each game.
sweep_managed_worlds() {
    local LC_ALL=C root dir name base id task primary=.
    local pattern='^([a-z][a-z0-9_]{0,39})_g([1-9][0-9]{0,17})(_nether|_the_end)?$'
    local -a roots=(.)
    local -A newest=()
    if [[ ! -L world && ! -L world/dimensions && ! -L world/dimensions/minecraft && -d world/dimensions/minecraft ]]; then
        primary=world/dimensions/minecraft
        roots+=("$primary")
    fi
    for dir in "$primary"/*_g[1-9]*; do
        name="${dir##*/}"
        [[ "$name" =~ $pattern && -z "${BASH_REMATCH[3]}" ]] || continue
        base="${BASH_REMATCH[1]}"
        id="${BASH_REMATCH[2]}"
        if (( id > ${newest[$base]:-0} )) && clean_generation "$dir"; then
            newest[$base]="$id"
        fi
    done
    for root in "${roots[@]}"; do
        for dir in "$root"/*_g[1-9]*; do
            name="${dir##*/}"
            [[ "$name" =~ $pattern ]] || continue
            base="${BASH_REMATCH[1]}"
            id="${BASH_REMATCH[2]}"
            [[ "$root" == "$primary" && "${newest[$base]:-}" == "$id" ]] && continue
            owns_dimension "$dir" && rm -rf --one-file-system -- "$dir"
        done
    done
    [[ ! -L plugins && ! -L plugins/Chunky && ! -L plugins/Chunky/tasks ]] || return 0
    for dir in plugins/Chunky/tasks plugins/Chunky/tasks/minecraft; do
        [[ ! -L "$dir" && -d "$dir" ]] || continue
        for task in "$dir"/*_g[1-9]*.properties; do
            name="${task##*/}"
            [[ "${name%.properties}" =~ $pattern && ! -L "$task" && -f "$task" ]] || continue
            rm -f -- "$task"
        done
    done
}

while true; do
    if [[ -e "$marker_path" || -L "$marker_path" ]]; then
        if [[ ! -f "$marker_path" || -L "$marker_path" ]]; then
            echo "[BingoReset] Reset marker is not a regular file: $marker_path" >&2
            exit 74
        fi
        if ! process_reset_marker; then
            echo "[BingoReset] Refusing to start Folia after an unsafe reset handoff" >&2
            exit 74
        fi
    fi

    if ((stop_requested)); then
        exit 0
    fi
    echo "[BingoReset] Starting Folia"
    "$@" <&0 &
    child_pid=$!
    if ((stop_requested)); then
        forward_stop
    fi

    child_status=0
    while true; do
        wait "$child_pid"
        child_status=$?
        if ! kill -0 "$child_pid" 2>/dev/null; then
            break
        fi
    done
    child_pid=""
    sweep_managed_worlds

    if ((!stop_requested)) && [[ -f .cc-world-restart && ! -L .cc-world-restart && $(<.cc-world-restart) == dual-idle ]]; then
        rm -- .cc-world-restart || exit 74
        continue
    fi
    if ((stop_requested)) || [[ ! -e "$marker_path" && ! -L "$marker_path" ]]; then
        exit "$child_status"
    fi
done
