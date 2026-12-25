#!/bin/bash
# Shared check: rejects any candidate string referencing /mnt.
# Prints the block reason to stderr and exits 2 when blocked, else exits 0.

for candidate in "$@"; do
	if [ -n "$candidate" ] && printf '%s\n' "$candidate" | grep -qE '(^|[[:space:]/])/mnt(/|$| )'; then
		echo "Blocked: this tool call references /mnt, which is off-limits in this project." >&2
		exit 2
	fi
done

exit 0