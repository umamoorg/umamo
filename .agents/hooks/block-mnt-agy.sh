#!/bin/bash
# Antigravity PreToolUse adapter for block-mnt-check.sh.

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
	path_arg=$(printf '%s' "$input" | jq -r '.toolCall.args.Path // empty')
	command_arg=$(printf '%s' "$input" | jq -r '.toolCall.args.CommandLine // empty')
	cwd_arg=$(printf '%s' "$input" | jq -r '.toolCall.args.Cwd // empty')
	file_path_arg=$(printf '%s' "$input" | jq -r '.toolCall.args.file_path // empty')
	command_legacy=$(printf '%s' "$input" | jq -r '.toolCall.args.command // empty')
	notebook_arg=$(printf '%s' "$input" | jq -r '.toolCall.args.notebook_path // empty')
elif command -v python3 > /dev/null; then
	mapfile -d '' fields < <(printf '%s' "$input" | python3 -I -c '
import json, sys
data = json.load(sys.stdin)
args = (data.get("toolCall") or {}).get("args") or {}
for key in ("Path", "CommandLine", "Cwd", "file_path", "command", "notebook_path"):
    val = args.get(key)
    sys.stdout.write((val if isinstance(val, str) else "") + "\0")
')
	path_arg="${fields[0]:-}"
	command_arg="${fields[1]:-}"
	cwd_arg="${fields[2]:-}"
	file_path_arg="${fields[3]:-}"
	command_legacy="${fields[4]:-}"
	notebook_arg="${fields[5]:-}"
else
	printf '{"decision":"ask"}\n'
	exit 0
fi

reason=$("$hook_directory/block-mnt-check.sh" "$path_arg" "$command_arg" "$cwd_arg" "$file_path_arg" "$command_legacy" "$notebook_arg" 2>&1)
check_exit=$?

if [ "$check_exit" -eq 2 ]; then
	json_deny "$reason"
	exit 0
fi

printf '{"decision":"ask"}\n'
exit 0