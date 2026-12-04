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
ADB selection is --adb, $ADB, then the running local server executable.
The launcher needs an existing adb server for inventory, including --dry-run.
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
            (($# >= 2)) && [[ -n $2 ]] || fail 'Supply a value for each option that takes one. See --help.'
            case "$1" in
                --adb) adb=$2 ;;
                --scrcpy) scrcpy=$2 ;;
                --serial)
                    valid_serial "$2" || fail 'Use only letters, digits, dots, underscores, colons, or hyphens in a phone serial.'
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
    fail 'Use positive capture limits. See --help for bitrate suffixes.'
case "$fit" in letterbox|stretched|unscaled) ;; *) fail 'Use letterbox, stretched, or unscaled for --render-fit.' ;; esac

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

launching=
cleanup() {
    local pid retries active
    trap '' INT TERM
    if [[ -n $launching ]]; then
        for pid in $(jobs -pr; jobs -ps); do
            kill -TERM "$pid" 2>/dev/null || true
        done
        for ((retries=0; retries<10; retries++)); do
            active=$(jobs -pr; jobs -ps)
            [[ -n $active ]] || break
            sleep 0.1
        done
        for pid in $(jobs -pr; jobs -ps); do
            kill -KILL "$pid" 2>/dev/null || true
        done
    fi
    rmdir -- "$state/lock"
}

command -v lsof >/dev/null || fail 'Make lsof available on PATH to identify mirrors and the adb server.'
if [[ -z $dry ]]; then
    mkdir -p -- "$state" 2>/dev/null || fail 'Check that the PhoneMirror log directory is writable.'
    state=$(cd -P -- "$state" && pwd)
    mkdir -- "$state/lock" 2>/dev/null ||
        fail 'Mirror state is locked. Wait for the other invocation to finish. If none is running, remove the empty PhoneMirror lock directory.'
    trap cleanup EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
fi
found='' stop_failed=''
for slot in 1 2; do
    if running "$state/phone-$slot"; then
        case "$mode" in
            start) [[ -n $dry ]] || fail 'Mirrors are already running. Use --stop first.' ;;
            status) printf 'Phone %s: running\n' "$slot" ;;
            stop)
                pid=$mirror_pid
                kill -TERM "$pid" 2>/dev/null || true
                for ((attempt=0; attempt<10; attempt++)); do
                    running "$state/phone-$slot" && [[ $mirror_pid == "$pid" ]] || break
                    sleep 0.1
                done
                if running "$state/phone-$slot" && [[ $mirror_pid == "$pid" ]]; then
                    printf 'Phone %s is still running. Close its mirror window or retry --stop.\n' "$slot" >&2
                    stop_failed=1
                else
                    printf 'Phone %s: stopped\n' "$slot"
                fi ;;
        esac
        found=1
    fi
done
if [[ $mode != start ]]; then
    [[ -n $found ]] || printf 'No mirrors running.\n'
    if [[ -n $stop_failed ]]; then exit 1; fi
    exit 0
fi

# Query only the ADB listener and executable mappings, without process arguments.
unset ADB_SERVER_SOCKET ANDROID_ADB_SERVER_ADDRESS ANDROID_ADB_SERVER_PORT SCRCPY_SERVER_PATH
pids=$(lsof -nP -iTCP:5037 -sTCP:LISTEN -t 2>/dev/null) ||
    fail 'An existing adb server could not be verified. Check the companion connection before retrying.'
[[ $pids =~ ^[1-9][0-9]*$ ]] || fail 'Check that exactly one adb server listens on port 5037.'
server=$(lsof -a -p "$pids" -d txt -Fn 2>/dev/null |
    awk '/^n/ && !found {print substr($0, 2); found=1}') || server=
[[ -x $server ]] || fail 'Check that the running adb executable can be inspected by this user.'
adb=$(executable "${adb:-$server}") || fail 'Point --adb or ADB to an executable adb.'
scrcpy=$(executable "$scrcpy") || fail 'Put scrcpy on PATH or pass its executable with --scrcpy.'
protocol() {
    "$1" version 2>/dev/null | awk '/^Android Debug Bridge version [0-9.]+$/ {print $NF}'
}
if [[ ! $server -ef $adb ]]; then
    current=$(protocol "$server") || current=
    chosen=$(protocol "$adb") || chosen=
    [[ -n $current && $current == "$chosen" ]] ||
        fail 'Mirroring could drop the phone link. Unset ADB and omit --adb to use the running server executable.'
fi
export ADB="$adb"
listing=$("$adb" devices -l 2>/dev/null) || fail 'Could not list phones with adb. Check the companion connection before retrying.'

serials=() models=() all_serials=() unavailable=
while read -r line; do
    [[ -z $line || $line == 'List of devices attached' ]] && continue
    read -r serial status fields <<< "$line"
    [[ -n $serial ]] || continue
    valid_serial "$serial" || fail 'adb listed an invalid phone serial. Check the USB connections before retrying.'
    all_serials+=("$serial")
    case "$status" in
        device) ;;
        unauthorized)
            printf 'Phone %s is unauthorized. Unlock it and accept the USB debugging prompt.\n' "${#all_serials[@]}" >&2
            unavailable=1
            continue ;;
        offline)
            printf 'Phone %s is offline. Check its USB cable and reconnect it.\n' "${#all_serials[@]}" >&2
            unavailable=1
            continue ;;
        *) continue ;;
    esac
    model=
    if [[ $fields =~ (^|[[:space:]])model:([A-Za-z0-9._:-]+) ]]; then
        model=${BASH_REMATCH[2]}
    fi
    serials+=("$serial")
    models+=("$model")
done <<< "$listing"
[[ -z $unavailable ]] || exit 1
((${#serials[@]})) || fail 'No connected phones. Connect a phone with a USB data cable and unlock it.'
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
        [[ -n $match ]] || fail 'A selected phone is not connected. Check its USB cable or change the selection.'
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
        # The scrcpy inventory can include phones connected after launch.
        /^[A-Z]+:[[:space:]]+(-->[[:space:]]+)?[(](usb|tcpip)[)][[:space:]]+/ {next}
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
((h >= 100 && left >= 100 && width - left >= 100)) || fail 'Use a larger screen or adjust --split so that each slot is at least 100 points wide and high.'

if [[ -n $record ]]; then
    [[ $record == /* ]] || record=$PWD/$record
    [[ $record == "$(printf '%s' "$record" | redact)" ]] ||
        fail 'Choose a recording directory without a phone serial in its path.'
    for slot in "${!order[@]}"; do
        output=$record/phone-$((slot + 1)).mkv
        [[ ! -e $output && ! -L $output ]] || fail 'A recording already exists. Use a fresh directory.'
    done
    [[ -n $dry ]] || mkdir -p -- "$record" 2>/dev/null || fail 'Choose a writable recording directory.'
fi

if [[ -z $dry ]]; then
    for slot in 1 2; do
        base=$state/phone-$slot
        rm -f -- "$base.pipe" "$base.pid" "$base.log" 2>/dev/null ||
            fail 'Check that the PhoneMirror log directory is writable.'
    done
    for slot in "${!order[@]}"; do
        base=$state/phone-$((slot + 1))
        if ! { mkfifo -- "$base.pipe" && : > "$base.log"; } 2>/dev/null; then
            fail 'Check that the PhoneMirror log directory can store logs and pipes.'
        fi
    done
    launching=1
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
        nohup /bin/bash -c "$(declare -f redact); redact" 2>/dev/null > "$base.log" < "$base.pipe" &
        nohup "$scrcpy" "--serial=${serials[i]}" "${args[@]}" >/dev/null 2>&1 < /dev/null > "$base.pipe" 2>&1 &
        printf '%s\n' "$!" > "$base.pid" || fail 'Check that the PhoneMirror log directory can store process state.'
    fi
    x=$left w=$((width - left))
done
[[ -z $dry ]] || exit 0

sleep 3
result=0
for slot in "${!order[@]}"; do
    label="Phone $((slot + 1))"
    base=$state/phone-$((slot + 1))
    if ! running "$base"; then
        error=$(awk 'toupper($0) ~ /ERROR/ {print; exit}' "$base.log")
        printf '%s: %s\n' "$label" "${error:-mirror exited during startup}" >&2
        printf 'Check phone-%s.log in the PhoneMirror log directory before retrying.\n' "$((slot + 1))" >&2
        result=1
    fi
done
((result == 0)) || exit "$result"

launching=
for slot in "${!order[@]}"; do
    printf 'Phone %s: running\n' "$((slot + 1))"
done
