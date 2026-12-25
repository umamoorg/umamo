#!/bin/bash
# Claude Code PreToolUse adapter for block-mnt-check.sh.

input=$(cat)
hook_directory=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

if command -v jq > /dev/null; then
	file_path=$(printf '%s' "$input" | jq -r '.tool_input.file_path // empty')
	command=$(printf '%s' "$input" | jq -r '.tool_input.command // empty')
	notebook_path=$(printf '%s' "$input" | jq -r '.tool_input.notebook_path // empty')
elif command -v python3 > /dev/null; then
	mapfile -d '' fields < <(printf '%s' "$input" | python3 -I -c '
import json, sys
data = json.load(sys.stdin)
ti = data.get("tool_input") or {}
for key in ("file_path", "command", "notebook_path"):
    val = ti.get(key)
    sys.stdout.write((val if isinstance(val, str) else "") + "\0")
')
	file_path="${fields[0]:-}"
	command="${fields[1]:-}"
	notebook_path="${fields[2]:-}"
else
	exit 0
fi

exec "$hook_directory/block-mnt-check.sh" "$file_path" "$command" "$notebook_path"