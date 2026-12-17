#!/usr/bin/env bash
# Translate Notify.tla (PlusCal -> TLA+) and model-check it with TLC.
# Run from anywhere; paths are resolved relative to this script.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
JAR="$ROOT/tla/tla2tools.jar"

cd "$SCRIPT_DIR"

# PlusCal translation (idempotent; regenerates the TLA+ section in Notify.tla).
java -cp "$JAR" pcal.trans Notify.tla

# TLC model check. -config Notify.cfg carries the constants/invariants.
java -XX:+UseParallelGC -cp "$JAR" tlc2.TLC -config Notify.cfg Notify.tla "$@"
