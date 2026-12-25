#!/bin/bash
# Antigravity PreToolUse adapter for block-agent-commit-check.sh.

input=$(cat)
hook_directory=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

json_deny() {
	if command -v jq > /dev/null; then
		jq -n --arg reason "$1" '{decision: "deny", reason: $reason}'
	else
		python3 -I -c 'import json, sys; print(json.dumps({"decision": "deny", "reason": sys.argv[1]}))' "$1"
	fi
}

if command -v jq > /dev/null; then
	command_arg=$(printf '%s' "$input" | jq -r '.toolCall.args.CommandLine // empty')
	command_legacy=$(printf '%s' "$input" | jq -r '.toolCall.args.command // empty')
elif command -v python3 > /dev/null; then
	mapfile -d '' fields < <(printf '%s' "$input" | python3 -I -c '
import json, sys
data = json.load(sys.stdin)
args = (data.get("toolCall") or {}).get("args") or {}
for key in ("CommandLine", "command"):
    val = args.get(key)
    sys.stdout.write((val if isinstance(val, str) else "") + "\0")
')
	command_arg="${fields[0]:-}"
	command_legacy="${fields[1]:-}"
else
	printf '{"decision":"ask"}\n'
	exit 0
fi

reason=$("$hook_directory/block-agent-commit-check.sh" "$command_arg" "$command_legacy" 2>&1)
check_exit=$?

if [ "$check_exit" -eq 2 ]; then
	json_deny "$reason"
	exit 0
fi

printf '{"decision":"ask"}\n'
exit 0
