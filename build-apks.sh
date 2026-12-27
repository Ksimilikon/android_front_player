#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 || ( $1 != release && $1 != debug ) ]]; then
    echo "Использование: $0 release|debug" >&2
    exit 2
fi
mode=$1

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
output="$PWD/app/build/outputs/apk"
dir="$output/$mode"
mkdir -p "$output"
stage=$(mktemp -d "$output/.pair.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT

# The JNI build shares one output directory, so package each APK before switching modes.
for mods in true false; do
    ./gradlew ":app:assemble${mode^}" "-Pdream.withMods=$mods"
    version=$(sed -n 's/^[[:space:]]*"versionName":[[:space:]]*"\([^"]*\)".*/\1/p' "$dir/output-metadata.json")
    if [[ ! $version =~ ^[[:alnum:]_.+-]+$ ]]; then
        echo "Не удалось определить версию $mode" >&2
        exit 1
    fi
    suffix=without-mods
    if [[ $mods == true ]]; then
        suffix=with-mods
    fi
    cp "$dir/app-$mode.apk" "$stage/$mode-DreamPlayer-$version-$suffix.apk"
done

for apk in "$stage"/*.apk; do
    mv -- "$apk" "$output/"
    printf '%s\n' "$output/${apk##*/}"
done
