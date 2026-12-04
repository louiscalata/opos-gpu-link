#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
set +xv
# If adb exits on its own after verification, scrcpy may start a fresh server.
set -eo pipefail
export LC_ALL=C PATH="$PATH:/opt/homebrew/bin:/usr/local/bin"
unset CDPATH
umask 077

usage() { cat <<'USAGE'
Usage: demo_mirror.sh [--adb PATH] [--scrcpy PATH] [--serial SERIAL]... [--dry-run] [--record DIR]
                      [--screen WIDTHxHEIGHT] [--split PERCENT] [--borderless] [--lock-aspect]
                      [--render-fit letterbox|stretched|unscaled] [--max-fps N] [--video-bit-rate RATE] [--max-size N]
       demo_mirror.sh --status | --stop | --help
Start the companion connection first. Use trusted adb and scrcpy installations.
Use --serial for left-to-right order. Find frame-rate logs in ~/Library/Logs/PhoneMirror.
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
requested=()
while (($#)); do
    option=${1#--}
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --dry-run) dry=1; shift ;;
        --borderless|--lock-aspect) printf -v "${option//-/_}" '%s' 1; shift ;;
        --serial)
            valid_serial "${2:-}" || fail 'Supply a phone serial with letters, digits, dots, underscores, colons, or hyphens.'
            requested+=("$2"); shift 2 ;;
        --adb|--scrcpy|--screen|--split|--render-fit|--max-fps|--video-bit-rate|--max-size|--record)
            [[ -n ${2:-} ]] || fail 'Supply a value for each option that takes one. See --help.'
            printf -v "${option//-/_}" '%s' "$2"; shift 2 ;;
        *) fail 'Unknown option. See --help.' ;;
    esac
done
((${#requested[@]} <= 2)) || fail 'Select at most two phones.'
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
        { read -r pid && IFS= read -r started && IFS= read -r path; } < "$1"
}
if [[ -z $dry ]]; then
    if [[ $mode != start && ! -e $state && ! -L $state ]]; then
        printf 'No mirrors are running. Start the launcher to open them.\n'; exit 0
    fi
    mkdir -p -- "$state" 2>/dev/null && [[ -d $state && ! -L $state && -O $state &&
        $(stat -c %a "$state" 2>/dev/null || stat -f %Lp "$state" 2>/dev/null) == 700 ]] ||
        fail 'Use a private PhoneMirror log directory owned by this user.'
    stopping=() stale=() found=0 failed=0
    for slot in 1 2; do
        file=$state/phone-$slot.pid
        # Give a child already released by a previous start time to exec.
        if load "$file" && ! matches && same_start; then sleep 0.1; fi
        if ! load "$file" || ! matches; then stale+=("$file"); continue; fi
        found=1
        case "$mode" in
            start) fail 'Mirrors are already running. Use --status to check them or --stop to close them.' ;;
            status) printf 'Phone %s is running. Use --stop to close its mirror.\n' "$slot" ;;
            stop) kill -TERM "$pid" 2>/dev/null || true; stopping+=("$slot") ;;
        esac
    done
    if ((${#stale[@]})); then rm -f -- "${stale[@]}" 2>/dev/null || true; fi
    if [[ $mode != start ]]; then
        SECONDS=0
        for slot in "${stopping[@]}"; do
            file=$state/phone-$slot.pid
            while ((SECONDS < 3)) && load "$file" && matches; do sleep 0.1; done
            if load "$file" && matches; then
                printf 'Phone %s is still running. Close its mirror window and check with --status.\n' "$slot" >&2
                failed=1
            else
                rm -f -- "$file"
                printf 'Phone %s stopped. Start the launcher to open its mirror again.\n' "$slot"
            fi
        done
        ((found)) || printf 'No mirrors are running. Start the launcher to open them.\n'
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
serials=() models=() all_serials=() unavailable=
while read -r serial status fields; do
    [[ -n $serial ]] || continue
    valid_serial "$serial" || fail 'adb listed an invalid phone serial. Check the USB connections before retrying.'
    all_serials+=("$serial")
    case "$status" in
        device)
            model=
            if [[ $fields =~ (^|[[:space:]])model:([A-Za-z0-9._:-]+) ]]; then model=${BASH_REMATCH[2]}; fi
            serials+=("$serial"); models+=("$model") ;;
        unauthorized)
            printf 'Phone %s is unauthorized. Unlock it and accept the USB debugging prompt.\n' "${#all_serials[@]}" >&2
            unavailable=1 ;;
        offline)
            printf 'Phone %s is offline. Check that its USB cable is seated and the companion connection is healthy.\n' "${#all_serials[@]}" >&2
            unavailable=1 ;;
    esac
done <<< "$listing"
[[ -z $unavailable ]] || exit 1
((${#serials[@]})) || fail 'No connected phones. Connect a phone with a USB data cable and unlock it.'
order=()
if ((${#requested[@]})); then
    [[ ${requested[0]} != "${requested[1]:-}" ]] || fail 'Select two distinct phones.'
    for wanted in "${requested[@]}"; do
        for i in "${!serials[@]}"; do [[ ${serials[i]} != "$wanted" ]] || break; done
        [[ ${serials[i]} == "$wanted" ]] || fail 'A selected phone is not connected. Check its USB cable or change the selection.'
        order+=("$i")
    done
else
    ((${#serials[@]} <= 2)) || fail 'More than two phones are connected. Select up to two with --serial.'
    order=("${!serials[@]}")
    if ((${#order[@]} == 2)) && [[ ${models[1]} < ${models[0]} ]]; then order=(1 0); fi
fi
mask() {
    local value=$1 serial
    for serial in "${all_serials[@]}"; do value=${value//"$serial"/<serial>}; done
    printf '%s' "$value"
}
[[ -n $screen ]] || screen=$(osascript -l JavaScript -e 'ObjC.import("AppKit"); var s = $.NSScreen.screens.objectAtIndex(0).frame.size; s.width + "x" + s.height' 2>/dev/null) ||
    fail 'Could not read the main display size. Use --screen WIDTHxHEIGHT in points.'
[[ $screen =~ ^([1-9][0-9]{0,4})x([1-9][0-9]{0,4})$ ]] ||
    fail 'Use --screen WIDTHxHEIGHT in points.'
width=${BASH_REMATCH[1]} h=$((BASH_REMATCH[2] - 112))
left=$((width * split / 100))
if ((${#order[@]} == 1)); then left=$((width * 2 / 3)); fi
((h >= 100 && left >= 100 && width - left >= 100)) || fail 'Use a larger screen or adjust --split so that each slot is at least 100 points wide and high.'
resolve_dir() (
    if [[ -d ${1:-/} ]]; then cd -P -- "${1:-/}" && pwd -P; exit; fi
    [[ ! -e $1 && ! -L $1 ]] && parent=$(resolve_dir "${1%/*}") || exit 1
    printf '%s/%s\n' "${parent%/}" "${1##*/}"
)
if [[ -n $record ]]; then
    [[ $record == /* ]] || record=$PWD/$record
    while [[ $record != / && $record == */ ]]; do record=${record%/}; done
    resolved=$(resolve_dir "$record" 2>/dev/null) || fail 'Choose an accessible recording directory.'
    [[ $record == "$(mask "$record")" && $resolved == "$(mask "$resolved")" ]] ||
        fail 'Choose a recording directory without a phone serial in its path.'
    record=$resolved
    for slot in "${!order[@]}"; do
        output=$record/phone-$((slot + 1)).mkv
        [[ ! -e $output && ! -L $output ]] || fail 'A recording already exists. Use a fresh directory.'
    done
    [[ -n $dry ]] || mkdir -p -- "$record" 2>/dev/null || fail 'Choose a writable recording directory.'
fi
cleanup() {
    trap '' HUP INT TERM PIPE
    exec 3>&-
    for file in "$state"/phone-{1,2}.pid; do
        if load "$file" && same_start; then
            kill -TERM "$pid" 2>/dev/null || true
            sleep 0.1
            if same_start; then kill -KILL "$pid" 2>/dev/null || true; fi
            wait "$pid" 2>/dev/null || true
        fi
        rm -f -- "$file" 2>/dev/null || true
    done
}
if [[ -z $dry ]]; then
    state=$(cd -P -- "$state" 2>/dev/null && pwd -P) || fail 'Check that the PhoneMirror log directory is accessible.'
    [[ $state == "$(mask "$state")" && $scrcpy == "$(mask "$scrcpy")" && $scrcpy != *$'\n'* ]] ||
        fail 'Use log and scrcpy paths without phone serials or line breaks.'
    trap cleanup EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
    trap 'exit 129' HUP
    trap '' PIPE
    rm -f -- "$state"/phone-{1,2}.log 2>/dev/null ||
        fail 'Check that the PhoneMirror log directory is writable.'
fi
x=0 w=$left
if ((${#order[@]} == 1)); then x=$(((width - left) / 2)); fi
for slot in "${!order[@]}"; do
    i=${order[slot]} number=$((slot + 1))
    title=$(mask "${models[i]:-Phone-$number}"); title=$(mask "${title//_/ }")
    args=(--no-control --no-audio --no-power-on --no-terminal-title)
    [[ -n $lock_aspect ]] || args+=(--no-window-aspect-ratio-lock)
    args+=("--render-fit=$render_fit" '--background-color=#000000' "--window-title=$title"
           "--window-x=$x" --window-y=48 "--window-width=$w" "--window-height=$h"
           "--max-fps=$max_fps" "--video-bit-rate=$video_bit_rate" "--max-size=$max_size" --print-fps)
    [[ -z $borderless ]] || args+=(--window-borderless)
    [[ -z $record ]] || args+=("--record=$record/phone-$number.mkv")
    if [[ -n $dry ]]; then
        line=$(printf 'ADB=%q' "$adb"; printf ' %q' "$scrcpy" "--serial=<serial>" "${args[@]}")
        printf '%s\n' "$(mask "$line")"
    else
        file=$state/phone-$number.pid
        # The child reads EOF and exits if the launcher dies before publishing its identity.
        exec 3> >(
            trap '' HUP; trap - PIPE
            exec 2>/dev/null
            read -r begin && load "$file" && [[ $begin == "$pid" ]] || exit
            exec "$scrcpy" "--serial=${serials[i]}" "${args[@]}" </dev/null \
                > >(exec awk '/^INFO: [0-9]+ fps( \(\+[0-9]+ frames skipped\))?$/ {print; fflush()}' > "$state/phone-$number.log") 2>&1
        )
        pid=$!
        if ! started=$(started_at "$pid") || ! printf '%s\n' "$pid" "$started" "$scrcpy" > "$file"; then
            fail 'Check that the PhoneMirror log directory can store process state.'
        fi
        printf '%s\n' "$pid" >&3
        exec 3>&-
    fi
    x=$left w=$((width - left))
done
[[ -z $dry ]] || exit 0
sleep 3
for slot in "${!order[@]}"; do
    number=$((slot + 1))
    if load "$state/phone-$number.pid" && matches; then continue; fi
    fail "Phone $number could not open its mirror. Check scrcpy and the companion connection before retrying."
done
(printf 'Use --status to check the mirrors or --stop to close them.\n') 2>/dev/null || exit 1
trap - EXIT HUP INT TERM PIPE
