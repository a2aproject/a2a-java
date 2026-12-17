#!/usr/bin/env bash

set -euo pipefail

public_dir=${1:?Usage: copy-published-javadocs.sh <public-dir> <site-dir>}
site_dir=${2:?Usage: copy-published-javadocs.sh <public-dir> <site-dir>}

shopt -s nullglob
for apidocs in "$public_dir"/*/apidocs; do
    version=$(basename "$(dirname "$apidocs")")
    mkdir -p "$site_dir/$version"
    cp -R "$apidocs" "$site_dir/$version/"
done
