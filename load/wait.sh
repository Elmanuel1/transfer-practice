# How a test fails, and how it waits. The tests of load and debezium source it, from the root of the repository.
# shellcheck shell=bash

# A test can set another limit after it has sourced this.
WAIT_SECONDS=90

fail() { echo "FAILED: $*" >&2; exit 1; }
until_true() {
    local end=$((SECONDS + WAIT_SECONDS))
    until "$@" > /dev/null 2>&1; do
        [ "$SECONDS" -lt "$end" ] || fail "waited too long for: $*"
        sleep 0.3
    done
}
