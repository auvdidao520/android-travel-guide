#!/usr/bin/env bash
# Run against Android's equivalent org.json library using a plain JVM; no Android SDK required.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
jsonjar="${1:?Usage: bash tools/ovsa-client/check.sh /path/to/json-20240303.jar [absolute-server-dir]}"
tmp="$(mktemp -d)"
trap 'rm -r -- "$tmp"' EXIT
if command -v javac >/dev/null 2>&1; then
  compiler=(javac --release 17)
else
  # A JRE with jdk.compiler but not the JDK ct.sym can still check Java 17 syntax and execution.
  compiler=(java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17)
fi
src="$root/app/src/main/java/com/example/travelguide/itinerary"
"${compiler[@]}" -encoding UTF-8 -cp "$jsonjar" -d "$tmp" \
  "$src"/{OvsaClient,MapDraftWire,ItineraryRoute}.java "$here/ContractCheck.java"
cp="$tmp:$jsonjar"
java -cp "$cp" com.example.travelguide.itinerary.ContractCheck
if [[ -n "${2:-}" ]]; then
  node "$here/bridge-check.mjs" "$(cd "$2" && pwd)" "$cp"
fi
