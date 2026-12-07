#!/usr/bin/env bash
# Sets androidApp versionCode/versionName from a release version.
#
# The release tag is the source of truth; the values committed in androidApp/module.yaml only
# serve local debug builds. versionCode is MAJOR*10000 + MINOR*100 + PATCH, and it must grow,
# because a rebuild of an older tag would otherwise ship a version Play rejects as a downgrade.
set -euo pipefail

tag="${1:?usage: set-android-version.sh <version, e.g. v1.2.3 or 1.2.3>}"
v="${tag#v}"
v="${v%%-*}"
if [[ ! "$v" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
  echo "::error::release version '$tag' is not MAJOR.MINOR.PATCH" >&2
  exit 1
fi
code=$((10#${BASH_REMATCH[1]} * 10000 + 10#${BASH_REMATCH[2]} * 100 + 10#${BASH_REMATCH[3]}))

previous="$(git tag --list 'v[0-9]*' --sort=-v:refname | grep -vxF "v${v}" | head -1 || true)"
if [[ -n "$previous" ]]; then
  pv="${previous#v}"
  if [[ "$pv" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
    pcode=$((10#${BASH_REMATCH[1]} * 10000 + 10#${BASH_REMATCH[2]} * 100 + 10#${BASH_REMATCH[3]}))
    if ((code <= pcode)); then
      echo "::error::versionCode $code for $v is not newer than $pcode from $previous" >&2
      exit 1
    fi
  fi
fi

manifest="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/androidApp/module.yaml"
sed -i -E "s/^    versionCode: .*\$/    versionCode: ${code}/; s/^    versionName: \".*\"\$/    versionName: \"${v}\"/" "$manifest"
grep -qE "^    versionCode: ${code}\$" "$manifest"
grep -qE "^    versionName: \"${v}\"\$" "$manifest"
echo "android version: versionCode=${code} versionName=${v}"
