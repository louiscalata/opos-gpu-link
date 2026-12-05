#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
set +xv
# The launcher never runs adb start-server or adb shell.
# scrcpy runs adb start-server (a no-op with the verified server listening) and adb shell for read-only capture.
# Frame-rate lines can lag by some seconds.
# If adb exits on its own after verification, scrcpy may start a fresh server.
set -eo pipefail
export LC_ALL=C PATH="$PATH:/opt/homebrew/bin:/usr/local/bin"
unset CDPATH
umask 077

usage() { cat <<'USAGE'
Usage: demo_mirror.sh [--adb PATH] [--scrcpy PATH] [--model MODEL | --serial SERIAL]... [--dry-run] [--record DIR]
                      [--screen WIDTHxHEIGHT] [--split PERCENT] [--borderless] [--lock-aspect]
                      [--render-fit letterbox|stretched|unscaled] [--max-fps N] [--video-bit-rate RATE] [--max-size N]
       demo_mirror.sh --status | --stop | --help
Start the companion connection first. Use trusted adb and scrcpy installations.
Name up to two models in left-to-right order with --model. Case, hyphens and underscores are equivalent.
Use --serial instead to distinguish phones of the same model. With neither option, up to two phones are sorted by model.
Find frame-rate logs in ~/Library/Logs/PhoneMirror.
USAGE
}

fail() { printf '%s\n' "$1" >&2; exit 1; }
valid_serial() { [[ $1 =~ ^[A-Za-z0-9._:-]+$ ]]; }
positive() { [[ $1 =~ ^[1-9][0-9]{0,4}$ ]]; }
executable() {
    local path
    path=$(type -P -- "$1") && [[ -f $path && -x $path ]] || return 1
    (cd -- "$(dirname -- "$path")" && printf '%s/%s\n' "$PWD" "${path##*/}")
}

state=$HOME/Library/Logs/PhoneMirror
mode=start adb='' scrcpy=scrcpy
case ${1:-} in
    --stop|--status) (($# == 1)) || fail 'Use --stop or --status on its own.'; mode=${1#--}; shift ;;
esac
screen='' split=50 borderless='' lock_aspect='' record='' dry=''
max_fps=20 video_bit_rate=2M max_size=1280 render_fit=letterbox
requested=() wanted_models=()
while (($#)); do
    option=${1#--}
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --dry-run) dry=1; shift ;;
        --borderless|--lock-aspect) printf -v "${option//-/_}" '%s' 1; shift ;;
        --model)
            [[ ${2:-} =~ ^[A-Za-z0-9._-]+$ ]] || fail 'Supply a phone model code. See --help.'
            wanted_models+=("$2"); shift 2 ;;
        --serial)
            valid_serial "${2:-}" || fail 'Supply a phone serial with letters, digits, dots, underscores, colons, or hyphens.'
            requested+=("$2"); shift 2 ;;
        --adb|--scrcpy|--screen|--split|--render-fit|--max-fps|--video-bit-rate|--max-size|--record)
            [[ -n ${2:-} ]] || fail 'Supply a value for each option that takes one. See --help.'
            printf -v "${option//-/_}" '%s' "$2"; shift 2 ;;
        *) fail 'Unknown option. See --help.' ;;
    esac
done
((${#requested[@]} == 0 || ${#wanted_models[@]} == 0)) || fail 'Use --model or --serial on its own.'
((${#requested[@]} + ${#wanted_models[@]} <= 2)) || fail 'Select at most two phones.'
if ! positive "$split" || ((split >= 100)); then fail 'Use a split between 1 and 99.'; fi
positive "$max_fps" && positive "$max_size" && [[ $video_bit_rate =~ ^[1-9][0-9]{0,8}[KM]?$ ]] ||
    fail 'Use positive capture limits. See --help for bitrate suffixes.'
case "$render_fit" in letterbox|stretched|unscaled) ;; *) fail 'Use letterbox, stretched, or unscaled for --render-fit.' ;; esac

started_at() { ps -p "$1" -o lstart= 2>/dev/null; }
same_start() { [[ $pid =~ ^[1-9][0-9]*$ && -n $started && $(started_at "$pid") == "$started" ]]; }
matches() {
    local row stamp=${started%"${started##*[![:blank:]]}"}
    [[ $pid =~ ^[1-9][0-9]*$ && $path == /* && -n $stamp ]] || return 1
    row=$(ps -ww -p "$pid" -o lstart= -o command= 2>/dev/null) && [[ $row == "$stamp "* ]] || return 1
    row=${row#"$stamp"}
    [[ ${row#"${row%%[![:blank:]]*}"} == "$path --serial="* ]]
}
load() {
    [[ -f $1 && ! -L $1 ]] &&
        { read -r pid && IFS= read -r started && IFS= read -r path &&
            { IFS= read -r label || label=; IFS= read -r owner || owner=; }; } < "$1"
}
claim_start() {
    claim=$state/start
    trap finish EXIT
    local entry age stamp pending=
    trap 'pending=130' INT
    trap 'pending=143' TERM
    trap 'pending=129' HUP
    trap '' PIPE
    while ! mkdir -- "$claim" 2>/dev/null; do
        [[ -z $pending ]] || exit "$pending"
        [[ -w $state && ! -L $claim && ( ! -e $claim || -d $claim ) ]] ||
            fail 'Check that the PhoneMirror log directory is writable.'
        stamp=$(stat -c %Y "$claim" 2>/dev/null || stat -f %m "$claim" 2>/dev/null) || continue
        age=$(($(date +%s) - stamp))
        for entry in "$claim"/[0-9]*; do
            [[ -f $entry ]] || break
            if ((age < 60)) && kill -0 "${entry##*/}" 2>/dev/null; then break; fi
            if rm -- "$entry" 2>/dev/null; then
                rm -f -- "$state"/phone-{1,2}.pid."${entry##*/}"
                rmdir -- "$claim" 2>/dev/null || true
            fi
            continue 2
        done
        if [[ ! -f $entry ]]; then
            if ((age >= 2)); then rmdir -- "$claim" 2>/dev/null || true; fi
            sleep 0.1
            continue
        fi
        printf 'Another start is still running. Wait for its windows, then run --status.\n'
        exit 0
    done
    : > "$claim/$$"
    trap 'exit 130' INT; trap 'exit 143' TERM; trap 'exit 129' HUP
    [[ -z $pending ]] || exit "$pending"
}
finish() {
    trap '' HUP INT TERM PIPE
    for slot in "${!children[@]}"; do
        file=$state/phone-$slot.pid
        if load "$file" && [[ $pid == "${children[slot]}" ]] && same_start; then
            kill -TERM "$pid" 2>/dev/null || true
            sleep 0.1
            if same_start; then kill -KILL "$pid" 2>/dev/null || true; fi
            wait "$pid" 2>/dev/null || true
        fi
        if load "$file" && [[ $pid == "${children[slot]}" ]]; then rm -f -- "$file"; fi
        rm -f -- "$file.$$"
    done
    if rm -- "$claim/$$" 2>/dev/null; then rmdir -- "$claim" 2>/dev/null || true; fi
}
children=() running=()
if [[ -z $dry ]]; then
    if [[ $mode == start || -e $state || -L $state ]]; then
        mkdir -p -- "$state" 2>/dev/null && [[ -d $state && ! -L $state && -O $state &&
            $(stat -c %a "$state" 2>/dev/null || stat -f %Lp "$state" 2>/dev/null) == 700 ]] ||
            fail 'Use a private PhoneMirror log directory owned by this user.'
    fi
    if [[ $mode == start ]]; then claim_start; fi
    stopping=() failed=0
    for slot in 1 2; do
        file=$state/phone-$slot.pid
        if load "$file" && ! matches && same_start; then sleep 0.1; fi
        if load "$file" && matches; then
            running[slot]=$label
            case "$mode" in
                status) printf 'Phone %s (%s) is running. Use --stop to close its mirror.\n' "$slot" "${label:-unknown model}" ;;
                stop) kill -TERM "$pid" 2>/dev/null || true; stopping+=("$slot") ;;
            esac
        elif [[ $mode == status ]]; then
            label=
            { IFS= read -r label < "${file%.pid}.model"; } 2>/dev/null || true
            printf 'Phone %s (%s) is not running. Start the launcher to open its mirror.\n' "$slot" "${label:-unknown model}"
        fi
    done
    if [[ $mode == start ]] && ((${#wanted_models[@]} == 0 && ${#running[@]})); then
        fail 'Mirrors are already running. Use --status to check them or --stop to close them.'
    fi
    if [[ $mode != start ]]; then
        SECONDS=0
        for slot in "${stopping[@]}"; do
            file=$state/phone-$slot.pid
            while ((SECONDS < 3)) && load "$file" && matches; do sleep 0.1; done
            if load "$file" && matches; then
                printf 'Phone %s is still running. Close its mirror window and check with --status.\n' "$slot" >&2
                failed=1
            else
                printf 'Phone %s stopped. Start the launcher to open its mirror again.\n' "$slot"
            fi
        done
        if [[ $mode == stop && ${#stopping[@]} == 0 ]]; then
            printf 'No mirrors are running. Start the launcher to open them.\n'
        fi
        exit "$failed"
    fi
fi

# Query the smart socket directly so inventory cannot start or kill adb.
query() (
    exec 3<>/dev/tcp/127.0.0.1/5037 || exit 1
    printf '%04x%s' "${#1}" "$1" >&3
    read -r -t 2 -n 8 -u 3 reply && [[ $reply =~ ^OKAY[0-9a-fA-F]{4}$ ]] || exit 1
    length=${reply:4}
    ((16#$length)) || exit 0
    IFS= read -r -t 2 -d '' -n "$((16#$length))" -u 3 reply && printf '%s' "$reply"
)
unset ADB_SERVER_SOCKET ANDROID_ADB_SERVER_ADDRESS ANDROID_ADB_SERVER_PORT SCRCPY_SERVER_PATH
pids=$(lsof -nP -iTCP@127.0.0.1:5037 -sTCP:LISTEN -t 2>/dev/null) || pids=
[[ $pids =~ ^[1-9][0-9]*$ ]] ||
    fail 'An existing adb server could not be verified. Check the companion connection before retrying.'
current=$(query host:version 2>/dev/null) && [[ $current =~ ^[0-9a-fA-F]{4}$ ]] ||
    fail 'The adb server did not answer its version query. Check the companion connection before retrying.'
[[ -n $adb ]] || adb=$(lsof -a -p "$pids" -d txt -Fn 2>/dev/null |
    awk '/^n/ && !found {print substr($0, 2); found=1}') || adb=''
adb=$(executable "$adb" 2>/dev/null) || fail 'Pass the running server executable with --adb.'
scrcpy=$(executable "$scrcpy" 2>/dev/null) || fail 'Put scrcpy on PATH or pass its executable with --scrcpy.'
chosen=$("$adb" version 2>/dev/null | awk '/^Android Debug Bridge version [0-9.]+$/ {print $NF}') || chosen=
[[ $chosen == "1.0.$((16#$current))" ]] ||
    fail 'The adb versions differ. Omit --adb to use the running server executable or pass a matching client.'
export ADB="$adb"
listing=$(query host:devices-l 2>/dev/null) ||
    fail 'Could not list phones with adb. Check the companion connection before retrying.'
normalize() { printf '%s' "$1" | tr '[:upper:]-' '[:lower:]_'; }
serials=() models=() states=() all_serials=() order=() labels=() keys=()
while read -r serial status fields; do
    [[ -n $serial ]] || continue
    all_serials+=("$serial")
    model=
    if [[ $fields =~ (^|[[:space:]])model:([A-Za-z0-9._:-]+) ]]; then model=${BASH_REMATCH[2]}; fi
    serials+=("$serial"); models+=("$model"); states+=("$status")
done <<< "$listing"
mask() {
    local value=$1 serial
    for serial in "${all_serials[@]}"; do value=${value//"$serial"/<serial>}; done
    printf '%s' "$value"
}
available() {
    case "${states[$1]}" in
        device) valid_serial "${serials[$1]}" || fail 'adb listed an invalid phone serial. Check the USB connections before retrying.' ;;
        unauthorized) printf 'Phone %s is unauthorized. Unlock it and accept the USB debugging prompt.\n' "$2" >&2; return 1 ;;
        offline) printf 'Phone %s is offline. Check that its USB cable is seated and the companion connection is healthy.\n' "$2" >&2; return 1 ;;
        *) return 1 ;;
    esac
}
if ((${#wanted_models[@]} || ${#requested[@]})); then
    if ((${#wanted_models[@]})); then
        requested=()
        for model in "${wanted_models[@]}"; do requested+=("$(normalize "$model")"); done
        for model in "${models[@]}"; do keys+=("$(normalize "$model")"); done
    else
        keys=("${serials[@]}")
    fi
    [[ ${requested[0]} != "${requested[1]:-}" ]] || fail 'Select two distinct phones.'
    for i in "${!requested[@]}"; do
        slot=$((i + 1)) hits=()
        for j in "${!keys[@]}"; do
            if [[ ${keys[j]} == "${requested[i]}" ]]; then hits+=("$j"); fi
        done
        if ((${#wanted_models[@]})); then
            labels[slot]=$(mask "${wanted_models[i]}")
            ((${#hits[@]} <= 1)) || fail "More than one phone matches ${labels[slot]}. Select the phones with --serial."
            if ((${#hits[@]} == 0)); then
                printf 'Phone %s (%s) is not connected.\n' "$slot" "${labels[slot]}"
                continue
            fi
            available "${hits[0]}" "$slot" || continue
        else
            ((${#hits[@]} == 1)) || fail 'A selected phone is not connected. Check its USB cable or change the selection.'
            available "${hits[0]}" "$slot" || exit 1
        fi
        order[slot]=${hits[0]}
    done
else
    slot=0 unavailable=0
    for i in "${!serials[@]}"; do
        if available "$i" "$((i + 1))"; then order[++slot]=$i
        elif [[ ${states[i]} == offline || ${states[i]} == unauthorized ]]; then unavailable=1; fi
    done
    ((unavailable == 0)) || exit 1
    ((${#order[@]} <= 2)) || fail 'More than two phones are connected. Select up to two with --model or --serial.'
    if ((${#order[@]} == 2)) && [[ ${models[order[2]]} < ${models[order[1]]} ]]; then
        order=([1]="${order[2]}" [2]="${order[1]}")
    fi
fi
((${#order[@]})) || fail 'No connected phones. Connect a phone with a USB data cable and unlock it.'
for slot in "${!order[@]}"; do
    if [[ -n ${running[slot]+yes} ]]; then
        [[ ${running[slot]} == "${labels[slot]}" ||
            $(normalize "${running[slot]}") == "${requested[slot-1]}" ]] ||
            fail 'A different mirror is running in this slot. Use --stop before changing the selection.'
        unset 'order[slot]'
    fi
done
if ((${#order[@]} == 0)); then
    printf 'The connected mirrors are already running. Use --status to check them.\n'
    exit 0
fi
[[ -n $screen ]] || screen=$(osascript -l JavaScript -e 'ObjC.import("AppKit"); var s = $.NSScreen.screens.objectAtIndex(0).frame.size; s.width + "x" + s.height' 2>/dev/null) ||
    fail 'Could not read the main display size. Use --screen WIDTHxHEIGHT in points.'
[[ $screen =~ ^([1-9][0-9]{0,4})x([1-9][0-9]{0,4})$ ]] ||
    fail 'Use --screen WIDTHxHEIGHT in points.'
width=${BASH_REMATCH[1]} h=$((BASH_REMATCH[2] - 112))
left=$((width * split / 100))
if ((${#order[@]} == 1 && ${#wanted_models[@]} != 2)); then left=$((width * 2 / 3)); fi
((h >= 100 && left >= 100 && width - left >= 100)) || fail 'Use a larger screen or adjust --split so that each slot is at least 100 points wide and high.'
resolve_dir() (
    [[ ! -L $1 || -d $1 ]] || exit 1
    if [[ -d ${1:-/} ]]; then cd -P -- "${1:-/}" && pwd -P; exit; fi
    [[ ! -e $1 ]] && parent=$(resolve_dir "${1%/*}") || exit 1
    printf '%s/%s\n' "${parent%/}" "${1##*/}"
)
if [[ -n $record ]]; then
    [[ $record == /* ]] || record=$PWD/$record
    while [[ $record != / && $record == */ ]]; do record=${record%/}; done
    resolved=$(resolve_dir "$record" 2>/dev/null) || fail 'Choose an accessible recording directory.'
    [[ $record == "$(mask "$record")" && $resolved == "$(mask "$resolved")" ]] ||
        fail 'Choose a recording directory without a phone serial in its path.'
    record=$resolved
    timestamp=$(date +%Y%m%d-%H%M%S)
    [[ -n $dry ]] || mkdir -p -- "$record" 2>/dev/null || fail 'Choose a writable recording directory.'
fi
if [[ -z $dry ]]; then
    state=$(cd -P -- "$state" 2>/dev/null && pwd -P) || fail 'Check that the PhoneMirror log directory is accessible.'
    [[ $state == "$(mask "$state")" && $scrcpy == "$(mask "$scrcpy")" && $scrcpy != *$'\n'* ]] ||
        fail 'Use log and scrcpy paths without phone serials or line breaks.'
    for slot in 1 2; do
        [[ -z ${running[slot]+yes} ]] || continue
        rm -f -- "$state/phone-$slot.pid"
        if [[ -n ${labels[slot]} ]]; then printf '%s\n' "${labels[slot]}" > "$state/phone-$slot.model"
        else rm -f -- "$state/phone-$slot.model"; fi
    done
fi
for slot in "${!order[@]}"; do
    i=${order[slot]} x=0 w=$left side=left
    if ((slot == 2)); then x=$left w=$((width - left)) side=right; fi
    if ((${#order[@]} == 1 && ${#wanted_models[@]} != 2)); then x=$(((width - left) / 2)); fi
    label=${labels[slot]:-$(mask "${models[i]:-unknown model}")}
    labels[slot]=$label
    title=$(mask "${label//_/ }")
    args=(--no-control --no-audio --no-power-on --no-terminal-title)
    [[ -n $lock_aspect ]] || args+=(--no-window-aspect-ratio-lock)
    args+=("--render-fit=$render_fit" '--background-color=#000000' "--window-title=$title"
           "--window-x=$x" --window-y=48 "--window-width=$w" "--window-height=$h"
           "--max-fps=$max_fps" "--video-bit-rate=$video_bit_rate" "--max-size=$max_size" --print-fps)
    [[ -z $borderless ]] || args+=(--window-borderless)
    if [[ -n $record ]]; then
        stem=$record/mirror-$side-$timestamp
        output=$stem.mp4 counter=0
        while [[ -e $output || -L $output ]]; do output=$stem-$((++counter)).mp4; done
        args+=("--record=$output")
    fi
    if [[ -n $dry ]]; then
        line=$(printf 'ADB=%q' "$adb"; printf ' %q' "$scrcpy" "--serial=<serial>" "${args[@]}")
        printf '%s\n' "$(mask "$line")"
    else
        [[ -f $claim/$$ ]] || fail 'Another start took over. Use --status to check the mirrors.'
        file=$state/phone-$slot.pid
        rm -f -- "$state/phone-$slot.log"
        (
            trap '' HUP
            # Wait for the parent to publish the process identity before opening a window.
            for ((tick=0; tick<40; tick++)); do
                [[ -f $claim/$$ ]] || exit 1
                if load "$file" && [[ $owner == "$$" ]]; then
                    exec "$scrcpy" "--serial=${serials[i]}" "${args[@]}" </dev/null \
                        > >(exec awk '/^INFO: [0-9]+ fps( \(\+[0-9]+ frames skipped\))?$/ {print; fflush()}' > "$state/phone-$slot.log") 2>&1
                fi
                kill -0 "$$" 2>/dev/null || exit 1
                sleep 0.05
            done
            exit 1
        ) >/dev/null 2>&1 &
        pid=$! children[slot]=$!
        if ! started=$(started_at "$pid") || ! printf '%s\n' "$pid" "$started" "$scrcpy" "$label" "$$" > "$file.$$" ||
            ! mv -f -- "$file.$$" "$file"; then
            fail 'Check that the PhoneMirror log directory can store process state.'
        fi
    fi
done
[[ -z $dry ]] || exit 0
for ((tick=0; tick<=20; tick++)); do
    for slot in "${!children[@]}"; do
        pid=${children[slot]}
        if kill -0 "$pid" 2>/dev/null; then continue; fi
        code=0; wait "$pid" 2>/dev/null || code=$?
        rm -f -- "$state/phone-$slot.pid"
        unset 'children[slot]'
        printf 'The %s mirror stopped during startup with exit status %s. Check the USB cable and make sure the phone is unlocked.\n' "${labels[slot]}" "$code" >&2
    done
    ((${#children[@]} && tick < 20)) || break
    sleep 0.5
done
for slot in "${!children[@]}"; do
    if ! load "$state/phone-$slot.pid" || ! matches; then continue; fi
    running[slot]=${labels[slot]}
    (printf 'The %s mirror is running and its window should be open. If it is missing, run --stop and start again.\n' "${labels[slot]}") || exit 1
done
((${#running[@]})) || exit 1
(printf 'Use --status to check the mirrors or --stop to close them.\n') || exit 1
children=()
