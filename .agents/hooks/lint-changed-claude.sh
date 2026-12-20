#!/bin/bash
# Claude Code Stop adapter for lint-changed.sh.

hook_input=$(cat)
hook_directory=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

if command -v jq > /dev/null; then
	session_id=$(printf '%s' "$hook_input" | jq -r '.session_id // "unknown"' 2> /dev/null)
elif command -v python3 > /dev/null; then
	session_id=$(printf '%s' "$hook_input" | python3 -I -c 'import json, sys; print(json.load(sys.stdin).get("session_id") or "unknown")' 2> /dev/null)
else
	exit 0
fi

export UMAMO_HOOK_FORMAT=claude
export UMAMO_PROJECT_DIR="${CLAUDE_PROJECT_DIR:-$(cd "$hook_directory/../.." && pwd)}"
export UMAMO_SESSION_ID="${session_id:-unknown}"

exec "$hook_directory/lint-changed.sh"