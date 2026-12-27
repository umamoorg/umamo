#!/bin/bash
# Shared check: refuses the commands that commit, push, or publish on GitHub.
#
# A person writes every commit message and runs every commit, push, and GitHub publish (AGENTS.md, Hard
# rules).  This catches an agent reaching for one of those commands out of habit.  It is a guardrail, not
# a sandbox: a command built to slip past a regular expression gets through.
# Prints the block reason to stderr and exits 2 when blocked, else exits 0.

# Where a command word can start: a line start, a shell separator, a command substitution, a compound
# keyword, or the opening quote of an `sh -c` script.  A word inside another command's arguments, such as
# the pattern in `grep "git commit"`, is never at one.
command_start='(^|[;&|({!`]|\$\(|[[:space:]](then|do|else|xargs|eval)[[:space:]]|-c[[:space:]]+["'"'"'])'

# Words that run the command after them, and variable assignments ahead of it.
command_prefixes='([[:space:]]*(sudo|env|command|exec|nohup|time|[A-Za-z_][A-Za-z0-9_]*=[^[:space:]]*)[[:space:]]+)*'

# A directory in front of the executable, as in /usr/bin/git.
command_path='[[:space:]]*([^[:space:];&|()]*/)?'

# The options git takes before its subcommand, including those whose value is a separate word.
git_global_options='([[:space:]]+(-[Cc][[:space:]]+[^[:space:]]+|--(git-dir|work-tree|namespace|exec-path|config-env)[[:space:]]+[^[:space:]-][^[:space:]]*|-[A-Za-z]|--[A-Za-z-]+(=[^[:space:]]+)?))*'

# The subcommand ends at a space, a separator, a closing quote, or the line end, so commit-graph is not commit.
command_end='([[:space:];&|)`"'"'"']|$)'

blocked_patterns=(
	"${command_start}${command_prefixes}${command_path}git${git_global_options}[[:space:]]+(commit|push)${command_end}"
	"${command_start}${command_prefixes}${command_path}gh[[:space:]]+(pr[[:space:]]+(create|merge)|release[[:space:]]+create)${command_end}"
)

for candidate in "$@"; do
	if [ -z "$candidate" ]; then
		continue
	fi

	for blocked_pattern in "${blocked_patterns[@]}"; do
		if printf '%s\n' "$candidate" | grep -qE "$blocked_pattern"; then
			echo "Blocked: Agents do not run git commit, git push, gh pr create, gh pr merge, or gh release create in this project (AGENTS.md, Hard rules).  Leave the work in the working tree and say what changed; the person writes the commit message and commits." >&2
			exit 2
		fi
	done
done

exit 0
