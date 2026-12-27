#!/bin/bash
# Antigravity Stop adapter for lint-changed.sh.

hook_input=$(cat)
hook_directory=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

if command -v jq > /dev/null; then
	termination_reason=$(printf '%s' "$hook_input" | jq -r '.terminationReason // empty' 2> /dev/null)
	project_dir=$(printf '%s' "$hook_input" | jq -r '.cwd // empty' 2> /dev/null)
	session_id=$(printf '%s' "$hook_input" | jq -r '.conversationId // "unknown"' 2> /dev/null)
elif command -v python3 > /dev/null; then
	mapfile -d '' fields < <(printf '%s' "$hook_input" | python3 -I -c '
import json, sys
data = json.load(sys.stdin)
for key, default in (("terminationReason", ""), ("cwd", ""), ("conversationId", "unknown")):
    val = data.get(key)
    sys.stdout.write((val if isinstance(val, str) and val else default) + "\0")
')
	termination_reason="${fields[0]:-}"
	project_dir="${fields[1]:-}"
	session_id="${fields[2]:-unknown}"
else
	printf '{}\n'
	exit 0
fi

if [ -n "$termination_reason" ] && [ "$termination_reason" != "NO_TOOL_CALL" ]; then
	printf '{}\n'
	exit 0
fi

export UMAMO_HOOK_FORMAT=agy
export UMAMO_PROJECT_DIR="$project_dir"
export UMAMO_SESSION_ID="${session_id:-unknown}"

exec "$hook_directory/lint-changed.sh"