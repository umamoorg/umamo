#!/bin/bash
# Claude Code PreToolUse adapter for block-agent-commit-check.sh.

input=$(cat)
hook_directory=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

if command -v jq > /dev/null; then
	tool_command=$(printf '%s' "$input" | jq -r '.tool_input.command // empty')
elif command -v python3 > /dev/null; then
	tool_command=$(printf '%s' "$input" | python3 -I -c '
import json, sys
value = (json.load(sys.stdin).get("tool_input") or {}).get("command")
sys.stdout.write(value if isinstance(value, str) else "")
')
else
	exit 0
fi

exec "$hook_directory/block-agent-commit-check.sh" "$tool_command"
