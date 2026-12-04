#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail
export LC_ALL=C
export PATH="$PATH:/opt/homebrew/bin:/usr/local/bin"
umask 077

usage() {
    cat <<'USAGE'
Usage: demo_mirror.sh [--adb PATH] [--scrcpy PATH] [--serial SERIAL]...
                      [--screen WIDTHxHEIGHT] [--split PERCENT] [--borderless]
                      [--render-fit letterbox|stretched|unscaled] [--lock-aspect]
                      [--max-fps N] [--video-bit-rate RATE] [--max-size N]
                      [--record DIR] [--dry-run]
       demo_mirror.sh --status | --stop | --help

Mirror one or two phones with video only and device control disabled.
Repeat --serial to select phones in left-to-right order. Otherwise sort by model.
Use --screen to override main display dimensions in points. --split sets the
left slot percentage (default 50). A single slot is centered.
Use --borderless to remove decorations, --lock-aspect to try scrcpy's aspect
lock, or --render-fit to change how video fits (default letterbox).
The defaults cap capture at 20 fps and 1280 pixels on either axis and set
video bitrate to 2M. Use K or M suffixes for bitrate. Use --record DIR to
save one MKV per phone. --dry-run lists phones and prints masked commands.
Start positions are fixed by slot. scrcpy may resize windows on fold or rotation.
Logs and state live in ~/Library/Logs/PhoneMirror; each launch replaces the
previous logs. --status and --stop use that state without consulting adb.
ADB selection is --adb, $ADB, the local server executable, then PATH.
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
mode=start
if [[ ${1:-} == --stop || ${1:-} == --status ]]; then
    (($# == 1)) || fail 'Use --stop or --status on its own.'
    mode=${1#--}
    shift
fi
adb=${ADB:-}
scrcpy=scrcpy
screen='' split=50 borderless='' lock_aspect='' fit=letterbox record='' dry=''
fps=20 bitrate=2M size=1280
requested=()
while (($#)); do
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --borderless) borderless=1; shift ;;
        --lock-aspect) lock_aspect=1; shift ;;
        --dry-run) dry=1; shift ;;
        --adb|--scrcpy|--serial|--screen|--split|--render-fit|--max-fps|--video-bit-rate|--max-size|--record)
            (($# >= 2)) && [[ -n $2 ]] || fail 'An option needs a value.'
            case "$1" in
                --adb) adb=$2 ;;
                --scrcpy) scrcpy=$2 ;;
                --serial)
                    valid_serial "$2" || fail 'Invalid phone serial.'
                    requested+=("$2") ;;
                --screen) screen=$2 ;;
                --split) split=$2 ;;
                --render-fit) fit=$2 ;;
                --max-fps) fps=$2 ;;
                --video-bit-rate) bitrate=$2 ;;
                --max-size) size=$2 ;;
                --record) record=$2 ;;
            esac
            shift 2 ;;
        *) fail 'Unknown option. See --help.' ;;
    esac
done
((${#requested[@]} <= 2)) || fail 'Select at most two phones.'
if ! positive "$split" || ((split >= 100)); then fail 'Use a split between 1 and 99.'; fi
positive "$fps" && positive "$size" && [[ $bitrate =~ ^[1-9][0-9]{0,8}[KM]?$ ]] ||
    fail 'Use positive capture limits.'
case "$fit" in letterbox|stretched|unscaled) ;; *) fail 'Invalid render fit.' ;; esac

running() {
    local pid files
    [[ -f $1.pid && -p $1.pipe ]] || return 1
    read -r pid < "$1.pid" || return 1
    # A reused PID has no stdout descriptor for this launch's FIFO.
    [[ $pid =~ ^[1-9][0-9]*$ ]] || return 1
    files=$(lsof -a -p "$pid" -d 1 -Fn 2>/dev/null) || return 1
    [[ $files == *$'\n'"n$1.pipe" ]] || return 1
    mirror_pid=$pid
}

command -v lsof >/dev/null || fail 'lsof is required to identify mirrors and the adb server.'
if [[ -z $dry ]]; then
    mkdir -p -- "$state" 2>/dev/null || fail 'Could not create mirror state.'
    state=$(cd -P -- "$state" && pwd)
    mkdir -- "$state/lock" 2>/dev/null || fail 'Mirror state is locked by another invocation.'
    trap 'rmdir -- "$state/lock"' EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
fi
found=
for slot in 1 2; do
    if running "$state/phone-$slot"; then
        case "$mode" in
            start) [[ -n $dry ]] || fail 'Mirrors are already running. Use --stop first.' ;;
            status) printf 'Phone %s: running\n' "$slot" ;;
            stop)
                kill -TERM "$mirror_pid" 2>/dev/null || fail 'Could not stop a mirror.'
                printf 'Phone %s: stop requested\n' "$slot" ;;
        esac
        found=1
    fi
done
if [[ $mode != start ]]; then
    [[ -n $found ]] || printf 'No mirrors running.\n'
    exit 0
fi

# Query only the ADB listener and executable mappings, without process arguments.
unset ADB_SERVER_SOCKET ANDROID_ADB_SERVER_ADDRESS ANDROID_ADB_SERVER_PORT SCRCPY_SERVER_PATH
pids=$(lsof -nP -iTCP:5037 -sTCP:LISTEN -t 2>/dev/null) || pids=
server=
if [[ -n $pids ]]; then
    [[ $pids =~ ^[1-9][0-9]*$ ]] || fail 'Could not identify a single adb server.'
    server=$(lsof -a -p "$pids" -d txt -Fn 2>/dev/null |
        awk '/^n/ && !found {print substr($0, 2); found=1}') || server=
    [[ -x $server ]] || fail 'Could not identify the running adb executable.'
fi
adb=$(executable "${adb:-${server:-adb}}") || fail 'adb was not found.'
scrcpy=$(executable "$scrcpy") || fail 'scrcpy was not found.'
protocol() {
    "$1" version 2>/dev/null | awk '/^Android Debug Bridge version [0-9.]+$/ {print $NF}'
}
if [[ -n $server && ! $server -ef $adb ]]; then
    current=$(protocol "$server") || current=
    chosen=$(protocol "$adb") || chosen=
    [[ -n $current && $current == "$chosen" ]] ||
        fail 'The chosen adb protocol could not be matched to the running server, so mirroring could drop the phone link.'
fi
export ADB="$adb"
listing=$("$adb" devices -l 2>/dev/null) || fail 'Could not list phones with adb.'

serials=() models=() all_serials=() unavailable=
while read -r serial status fields; do
    case "$status" in device|unauthorized|offline) ;; *) continue ;; esac
    valid_serial "$serial" || fail 'adb listed an invalid phone serial.'
    all_serials+=("$serial")
    if [[ $status != device ]]; then
        printf 'Phone %s is %s.\n' "${#all_serials[@]}" "$status" >&2
        unavailable=1
        continue
    fi
    model=
    if [[ $fields =~ (^|[[:space:]])model:([A-Za-z0-9._:-]+) ]]; then
        model=${BASH_REMATCH[2]}
    fi
    serials+=("$serial")
    models+=("$model")
done <<< "$listing"
[[ -z $unavailable ]] || exit 1
((${#serials[@]})) || fail 'No connected phones.'
order=()
if ((${#requested[@]})); then
    if ((${#requested[@]} == 2)) && [[ ${requested[0]} == "${requested[1]}" ]]; then
        fail 'Select two distinct phones.'
    fi
    for wanted in "${requested[@]}"; do
        match=
        for ((i=0; i<${#serials[@]}; i++)); do
            if [[ ${serials[i]} == "$wanted" ]]; then match=$i; break; fi
        done
        [[ -n $match ]] || fail 'A selected phone is not connected.'
        order+=("$match")
    done
else
    case ${#serials[@]} in
        1) order=(0) ;;
        2) if [[ ${models[1]} < ${models[0]} ]]; then order=(1 0); else order=(0 1); fi ;;
        *) fail 'More than two phones are connected. Select up to two with --serial.' ;;
    esac
fi

export MIRROR_REDACT="${all_serials[*]}"
redact() {
    awk '
        BEGIN {count = split(ENVIRON["MIRROR_REDACT"], serials, " ")}
        {
            rest = $0
            while (length(rest)) {
                first = 0
                longest = 0
                for (i = 1; i <= count; ++i) {
                    pos = index(rest, serials[i])
                    if (pos && (!first || pos < first || (pos == first && length(serials[i]) > longest))) {
                        first = pos
                        longest = length(serials[i])
                    }
                }
                if (!first) break
                printf "%s<serial>", substr(rest, 1, first - 1)
                rest = substr(rest, first + longest)
            }
            print rest
            fflush()
        }'
}

if [[ -z $screen ]]; then
    screen=$(osascript -l JavaScript -e 'ObjC.import("AppKit"); var s = $.NSScreen.screens.objectAtIndex(0).frame.size; s.width + "x" + s.height' 2>/dev/null) ||
        fail 'Could not read the main display size. Use --screen WIDTHxHEIGHT in points.'
fi
[[ $screen =~ ^([1-9][0-9]{0,4})x([1-9][0-9]{0,4})$ ]] ||
    fail 'Use --screen WIDTHxHEIGHT in points.'
width=${BASH_REMATCH[1]} height=${BASH_REMATCH[2]}
h=$((height - 112))
left=$((width * split / 100))
if ((${#order[@]} == 1)); then left=$((width * 2 / 3)); fi
((h >= 100 && left >= 100 && width - left >= 100)) || fail 'The screen or split is too small.'

if [[ -n $record ]]; then
    [[ $record == /* ]] || record=$PWD/$record
    [[ $record == "$(printf '%s' "$record" | redact)" ]] ||
        fail 'The recording directory contains a phone serial.'
    for slot in "${!order[@]}"; do
        output=$record/phone-$((slot + 1)).mkv
        [[ ! -e $output && ! -L $output ]] || fail 'A recording already exists. Use a fresh directory.'
    done
    [[ -n $dry ]] || mkdir -p -- "$record" 2>/dev/null || fail 'Could not create the recording directory.'
fi

if [[ -z $dry ]]; then
    for slot in 1 2; do
        base=$state/phone-$slot
        rm -f -- "$base.pipe" "$base.pid" "$base.log"
    done
fi
x=0
if ((${#order[@]} == 1)); then x=$(((width - left) / 2)); fi
w=$left
for slot in "${!order[@]}"; do
    i=${order[slot]}
    label=Phone-$((slot + 1))
    base=$state/phone-$((slot + 1))
    title=$(printf '%s\n' "${models[i]:-$label}" | redact)
    title=$(printf '%s\n' "${title//_/ }" | redact)
    args=(--no-control --no-audio --no-power-on --no-terminal-title)
    [[ -n $lock_aspect ]] || args+=(--no-window-aspect-ratio-lock)
    args+=("--render-fit=$fit" '--background-color=#000000' "--window-title=$title"
           "--window-x=$x" --window-y=48 "--window-width=$w" "--window-height=$h"
           "--max-fps=$fps" "--video-bit-rate=$bitrate" "--max-size=$size" --print-fps)
    [[ -z $borderless ]] || args+=(--window-borderless)
    [[ -z $record ]] || args+=("--record=$record/phone-$((slot + 1)).mkv")
    if [[ -n $dry ]]; then
        (printf 'ADB=%q' "$adb"; printf ' %q' "$scrcpy" "--serial=<serial>" "${args[@]}"; printf '\n') | redact
    else
        mkfifo -- "$base.pipe"
        nohup "$scrcpy" "--serial=${serials[i]}" "${args[@]}" < /dev/null > "$base.pipe" 2>&1 &
        printf '%s\n' "$!" > "$base.pid"
        nohup /bin/bash -c "$(declare -f redact); redact" < "$base.pipe" > "$base.log" 2>/dev/null &
    fi
    x=$left w=$((width - left))
done
[[ -z $dry ]] || exit 0

sleep 3
result=0
for slot in "${!order[@]}"; do
    label="Phone $((slot + 1))"
    base=$state/phone-$((slot + 1))
    if running "$base"; then
        printf '%s: running\n' "$label"
    else
        error=$(awk 'toupper($0) ~ /ERROR/ {print; exit}' "$base.log")
        printf '%s: %s\n' "$label" "${error:-mirror exited during startup}" >&2
        result=1
    fi
done
exit "$result"
