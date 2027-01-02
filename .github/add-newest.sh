#!/bin/bash
# Adds the changes of the original Forge project to this build. Nothing is pushed.
# If the newest change touches the same lines as this fork, the newest change that fits is taken, and the build goes on.
set -e
git config user.name build && git config user.email build@localhost
git fetch -q --filter=blob:none https://github.com/Card-Forge/forge "${1:-master}"
newest=$(git rev-parse FETCH_HEAD)
if git merge -q --no-edit "$newest"; then
  git log -1 --format='newest change of the original: %h %cs %s' "$newest"
  exit 0
fi
git diff --name-only --diff-filter=U | sed 's/^/changed on both sides: /'
git merge --abort
fits() { git merge-tree --write-tree HEAD "$1" > /dev/null 2>&1; }
list=$(git rev-list --first-parent "HEAD..$newest") # newest first
low=1; high=$(echo "$list" | wc -l | tr -d ' '); found=
while [ "$low" -le "$high" ]; do
  middle=$(((low + high) / 2)); commit=$(echo "$list" | sed -n "${middle}p")
  if fits "$commit"; then found=$commit; high=$((middle - 1)); else low=$((middle + 1)); fi
done
if [ -n "$found" ] && git merge -q --no-edit "$found"; then
  echo "::warning title=Not all changes of the original project::$(git log -1 --format='The newest that fits is from %cs: %s' "$found")"
else
  git merge --abort 2> /dev/null || true
  echo "::warning title=No changes of the original project::They do not fit to this fork now. The build goes on without them."
fi
