#!/usr/bin/env bash
# Lets Claude drive build / deploy / debug through files in tools/queue/.
# It only runs tools/dev.sh with an allow-listed sub-command and checked
# arguments — nothing else. Stop it any time with Ctrl-C.
#
# Request:  tools/queue/req-<id>   one line: "<command> [args...]"
# Result:   tools/queue/out-<id>   output, then a last line "EXIT <code>"
set -u
cd "$(dirname "$0")/.."
mkdir -p tools/queue
echo "devloop: watching $(pwd)/tools/queue  (Ctrl-C to stop)"

allowed=" connect devices build install launch stop deploy logs screenshot key ls info emulator focus ui layers "

while true; do
  for req in tools/queue/req-*; do
    [[ -e "$req" ]] || continue
    id="${req##*/req-}"
    [[ "$id" =~ ^[a-z0-9-]{1,40}$ ]] || { rm -f "$req"; continue; }
    line="$(head -n 1 "$req")"; rm -f "$req"
    read -r -a args <<< "$line"
    cmd="${args[0]:-}"
    out="tools/queue/out-$id"
    if [[ "$allowed" != *" $cmd "* ]]; then
      echo "refused: '$cmd' is not allowed"$'\n'"EXIT 126" > "$out"; continue
    fi
    ok=1
    for a in "${args[@]:1}"; do
      [[ "$a" =~ ^[A-Za-z0-9_./:-]{1,200}$ ]] || ok=0
      [[ "$a" == *..* ]] && ok=0
    done
    if [[ $ok == 0 ]]; then echo "refused: bad argument"$'\n'"EXIT 126" > "$out"; continue; fi
    echo "$(date +%H:%M:%S) $line"
    tools/dev.sh "${args[@]}" > "$out.tmp" 2>&1
    code=$?
    echo "EXIT $code" >> "$out.tmp"
    mv "$out.tmp" "$out"
    echo "           -> exit $code"
  done
  sleep 1
done
