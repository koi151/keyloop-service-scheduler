#!/usr/bin/env bash
# Stop hook: run the same gate as CI whenever the code differs from the last state that
# passed, including changes the agent committed during the turn. Exit code 2 sends the
# failure back to the agent so it keeps working.
set -u

input="$(cat)"
max_send_backs=3
state_dir="${TMPDIR:-/tmp}/scheduler-stop-hook"
mkdir -p "$state_dir"

cd "${CLAUDE_PROJECT_DIR:-.}" || exit 0
git rev-parse --git-dir >/dev/null 2>&1 || exit 0

# Fingerprint of the code: the tree id of the working tree as it is now (tracked and
# untracked files, minus .gitignore), built in a throwaway index so the real one is not
# touched. Unlike `git diff HEAD`, it sees edits inside untracked files and works before
# the first commit.
tmp_index="$state_dir/index.$$"
trap 'rm -f "$tmp_index" "$tmp_index.lock"' EXIT   # also when the hook is killed mid-way
cp "$(git rev-parse --git-path index)" "$tmp_index" 2>/dev/null || rm -f "$tmp_index"
state="$(GIT_INDEX_FILE="$tmp_index" git add -A >/dev/null 2>&1 && GIT_INDEX_FILE="$tmp_index" git write-tree)"
rm -f "$tmp_index"
[ -n "$state" ] || state="unknown-$$"   # no fingerprint: never skip
if [ "$state" = "$(cat "$state_dir/last-passed" 2>/dev/null)" ]; then
  exit 0   # nothing changed since the last green run (e.g. a question-only turn)
fi

session_id="$(printf '%s' "$input" | sed -n 's/.*"session_id"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')"
counter="$state_dir/send-backs-${session_id:-unknown}"
send_backs="$(cat "$counter" 2>/dev/null || echo 0)"

if output="$(./gradlew check 2>&1)"; then
  case "$state" in unknown-*) ;; *) echo "$state" > "$state_dir/last-passed" ;; esac
  rm -f "$counter"
  exit 0
fi

# Do not trap the agent on a failure it cannot fix: after a few tries, stop and let a
# human look. The counter also covers hosts where stop_hook_active is not set.
if [ "$send_backs" -ge "$max_send_backs" ]; then
  echo "./gradlew check still fails after $max_send_backs attempts; handing over to a human." >&2
  rm -f "$counter"
  exit 0
fi
echo $((send_backs + 1)) > "$counter"

{
  echo "./gradlew check failed. Fix the cause; do not weaken a rule or a test:"
  printf '%s\n' "$output" | grep -E 'FAILED|error:|warning:|Exception|expected|Violation|> Task .*FAILED' | head -n 40
  echo "--- last lines ---"
  printf '%s\n' "$output" | tail -n 30
} >&2
exit 2
