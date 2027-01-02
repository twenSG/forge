#!/bin/bash
# One page for each version: takes the newest iPhone and Windows app from their own releases, and attaches
# them to a page with the date. The own releases stay, because old links go there.
set -euo pipefail
export TZ=Asia/Singapore
names=(iPhone:ios:forge-ios-unsigned.ipa:Forge-Rival-iPhone-unsigned.ipa Windows:windows:forge-windows-setup.exe:Forge-Rival-Windows-setup.exe)
today=$(date +%F)
last=$(gh release list --limit 100 --json tagName,publishedAt -q '[.[]|select(.tagName|test("^20[0-9]{2}-[0-9]{2}-[0-9]{2}$"))]|sort_by(.publishedAt)|last|.tagName+" "+.publishedAt')
read -r lastTag lastTime <<< "$last"
page=$today
# The two builds end at different times: all of them belong to one page, also after midnight
[ $(( $(date +%s) - $(date -d "$lastTime" +%s) )) -lt 43200 ] && page=$lastTag

mkdir -p files; table=""; : > files/versions.txt
for n in "${names[@]}"; do
  IFS=: read -r device tag file name <<< "$n"
  ok=""
  for try in 1 2 3 4 5; do # a build can be putting its new file there at this moment
    rm -f "files/$name"
    want=$(gh release view "$tag" --json assets -q ".assets[]|select(.name==\"$file\")|.digest+\" \"+.updatedAt" || true)
    if [ -n "$want" ] && gh release download "$tag" -p "$file" -O "files/$name" && [ "sha256:$(sha256sum "files/$name" | cut -d' ' -f1)" = "${want% *}" ]; then ok=1; break; fi
    sleep 60
  done
  [ -n "$ok" ] || { echo "::error::$tag/$file could not be read"; exit 1; }
  # for the update inside the app; an app from before this has no number
  number=$(gh release download "$tag" -p number.txt -O - 2>/dev/null || true)
  [ -n "$number" ] && echo "$tag $number $(stat -c %s "files/$name") ${want:7:64} $name" >> files/versions.txt
  table+="| **$device** | $name | $(LC_ALL=C date -d "${want#* }" '+%-d %B %Y, %H:%M') |"$'\n'
done

{
  echo "## Downloads"
  echo
  echo "Open **Assets** below and take the file for your device."
  echo
  echo "| Device | File | Made (Singapore time) |"
  echo "|---|---|---|"
  echo "$table"
  echo "- **Install it on top of the old app. Do not delete the old app, or your decks are lost.**"
  echo "- iPhone and iPad: sign the file with Sideloadly and your own Apple account. With a free account, do this again every 7 days."
  echo "- Windows: if a blue warning comes, choose More info, then Run anyway."
  echo "- versions.txt, source.json and the two \"Source code\" files are not apps."
  echo
  echo "## What is new"
  echo
  # Text that is older than the page before was already on that page
  if [ "$page" = "$lastTag" ] || [ "$(git log -1 --format=%ct -- .github/whats-new.md)" -gt "$(date -d "$lastTime" +%s)" ]; then cat .github/whats-new.md
  else echo "- The newest cards and repairs of the original project. Rival is the same as in the version before."; fi
  echo
  echo "This is a changed version of [Forge](https://github.com/Card-Forge/forge), not made by the Forge project."
} > notes.md
cat notes.md

python3 .github/ios-source.py "$page"

title="Forge Rival - $(LC_ALL=C date -d "$page" '+%-d %B %Y')"
if gh release view "$page" > /dev/null 2>&1; then
  gh release upload "$page" files/* --clobber
  gh release edit "$page" --title "$title" --notes-file notes.md --latest
else
  gh release create "$page" files/* --target "$GITHUB_SHA" --title "$title" --notes-file notes.md --latest
fi
# There is no Android app any more (2 January 2027)
gh release delete-asset "$page" Forge-Rival-Android.apk -y 2>/dev/null || true
if gh release view 2026-12-29 --json body -q .body > old.md 2>/dev/null && grep -q "Android" old.md; then
  grep -v "Android" old.md > new.md && gh release edit 2026-12-29 --notes-file new.md
fi
gh release view "$page" --json url,assets -q '.url, (.assets[]|.name+" "+(.size|tostring))'
