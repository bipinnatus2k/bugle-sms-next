#!/usr/bin/env bash
# Run a Gradle command, retrying only when dependency resolution was rate-limited.
#
# Maven Central intermittently answers 429 "Too Many Requests"; Gradle then disables
# the whole repository for the build, so unrelated modules fail with "Could not
# resolve all files". A short backoff usually clears it. Real build/test failures are
# NOT retried — they exit immediately with the original status.
#
# Usage: .github/scripts/gradle-retry.sh ./gradlew :app:assembleDebug --no-daemon ...
set -u

attempts=3
log_file="${GRADLE_RETRY_LOG:-${TMPDIR:-/tmp}/gradle-retry.log}"

for attempt in $(seq 1 "$attempts"); do
  set +e
  "$@" > "$log_file" 2>&1
  status=$?
  set -e
  tail -n 60 "$log_file"
  if [ "$status" -eq 0 ]; then
    exit 0
  fi
  if [ "$attempt" -lt "$attempts" ] && grep -qE "429 Too Many Requests|Could not resolve all files|Could not GET" "$log_file"; then
    echo "::warning::Gradle dependency resolution was rate-limited (attempt $attempt/$attempts); retrying in 30s"
    sleep 30
    continue
  fi
  exit "$status"
done

exit 1
