#!/usr/bin/env bash
# Sets the version of every module of the repo.
#
# Every pom declares its version as ${revision}${sha1}${changelist}, and the
# parent pom defines revision and changelist once. So a new version is two
# lines in one file — this script writes them, and refuses to guess when the
# file does not look the way it expects.
#
#   ./set-version.sh 0.4.6             # a release:  revision 0.4.6, changelist empty
#   ./set-version.sh 0.4.7-SNAPSHOT    # a snapshot: revision 0.4.7, changelist -SNAPSHOT
#
# The release workflow calls it for both of its version changes. The npm
# packages are not touched; `npm version` sets those (see RELEASING.md).
set -euo pipefail

version=${1:?usage: set-version.sh <version>, e.g. 0.4.6 or 0.4.7-SNAPSHOT}
case "$version" in
    *-SNAPSHOT) revision=${version%-SNAPSHOT}; changelist=-SNAPSHOT ;;
    *)          revision=$version;             changelist= ;;
esac
if ! printf '%s' "$revision" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
    echo "set-version: '$version' is not MAJOR.MINOR.PATCH or MAJOR.MINOR.PATCH-SNAPSHOT" >&2
    exit 1
fi

root=$(cd "$(dirname "$0")" && pwd)
pom="$root/parents/mc-semantic-ui-parent/pom.xml"
for property in revision changelist; do
    count=$(grep -Ec "^[[:space:]]*<$property>[^<]*</$property>[[:space:]]*$" "$pom" || true)
    if [ "$count" != 1 ]; then
        echo "set-version: expected exactly one <$property> line in $pom, found $count" >&2
        exit 1
    fi
done

REVISION=$revision CHANGELIST=$changelist perl -pi -e '
    s|^(\s*<revision>)[^<]*(</revision>\s*)$|$1$ENV{REVISION}$2|;
    s|^(\s*<changelist>)[^<]*(</changelist>\s*)$|$1$ENV{CHANGELIST}$2|;
' "$pom"

echo "set-version: revision=$revision changelist=${changelist:-<empty>}"
