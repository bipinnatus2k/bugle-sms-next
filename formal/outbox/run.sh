#!/usr/bin/env bash
# Translate the embedded PlusCal source and run TLC on the outbox model.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TLA_JAR="$ROOT/tla/tla2tools.jar"
OUTBOX_DIR="$ROOT/formal/outbox"

# pcal.trans rewrites Outbox.cfg and prepends a comment line; keep our config.
CFG_BAK="$(mktemp)"
cp "$OUTBOX_DIR/Outbox.cfg" "$CFG_BAK"
trap 'rm -f "$CFG_BAK"' EXIT

cd "$ROOT"
java -cp "$TLA_JAR" pcal.trans formal/outbox/Outbox.tla
mv "$CFG_BAK" "$OUTBOX_DIR/Outbox.cfg"
rm -f "$OUTBOX_DIR/Outbox.old"

# TLC on Windows compares the module name against the supplied path and rejects
# "formal/outbox/Outbox.tla" when run from the repo root, so run inside the dir.
cd "$OUTBOX_DIR"
rm -rf states
# Single worker is the default for reproducibility; on this Windows host TLC
# 2026.12.16's multi-worker disk queue occasionally fails with a missing pool
# file ("StatePoolReader ..."). Override with TLC_WORKERS=auto if desired.
java -XX:+UseParallelGC -cp "$TLA_JAR" tlc2.TLC \
  -workers "${TLC_WORKERS:-1}" \
  -config Outbox.cfg \
  -metadir states \
  -cleanup \
  Outbox.tla
