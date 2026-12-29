#!/usr/bin/env bash
# Runs the ledger under load, and breaks things while callers pay. Prints the speeds, and fails when an answer or a
# balance is wrong. Needs Linux, Docker and Java 25. CALLERS and DURATION change the load.
set -euo pipefail
cd "$(dirname "$0")/.."

CALLERS=${CALLERS:-200}
DURATION=${DURATION:-20s}
OUT=$PWD/build/load
# shellcheck source=load/common.sh
source load/common.sh
# Another instance must become the writer well within this time.
WAIT_SECONDS=30

another_writer() { new=$(writer) && [ "$new" != "$1" ]; }
kill_the_writer() {
    for _ in 1 2; do
        killed=$(writer)
        started=$(now)
        kill -9 "$killed"
        broken "$started" "$(now)"
        until_true another_writer "$killed"
        for port in 9190 9191; do
            [ "${pids[$port]}" != "$killed" ] || start ledger-service "$port" ledger_service
        done
        sleep 3
    done
}

cut_the_connection() {
    for _ in 1 2 3 4 5; do
        until_true writer
        sleep 2
        started=$(now)
        cut=$(sql -c "SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype = 'advisory' AND granted")
        [ "$cut" = t ] || fail 'no connection was cut'
        broken "$started" "$(now)"
    done
}

stop_the_database() {
    started=$(now)
    docker kill "$SERVER" > /dev/null
    stopped=$(now)
    sleep 10
    docker start "$SERVER" > /dev/null
    until_true sql -c 'SELECT 1'
    broken "$started" "$stopped"
}

run() { # <name> <payments> <callers> <readers> <bad requests> [what breaks] [how many times]
    sql -c 'TRUNCATE told, breaks'
    duration=$DURATION
    [ -z "${6:-}" ] || duration=40s
    start_callers "$1" "$2" "$3" "$4" "$5" "$duration"
    if [ -n "${6:-}" ]; then
        sleep 5
        "$6"
    fi
    wait_for_callers "$1"
    [ -z "${6:-}" ] || check_breaks "$1" "$7"
    problems=$(check) || fail "the check of $1 did not run"
    [ -z "$problems" ] || fail "$1: $(head -n 20 <<< "$problems")"
    report "$1"
}

saved_alone() { sql -c "WITH alone AS (SELECT xmin::text FROM ledger_transactions WHERE starts_with(client_id, '$1_') GROUP BY xmin::text HAVING count(DISTINCT client_id) = 1) SELECT count(*) FROM alone"; }
when_alone() { sql -c "WITH alone AS (SELECT min(client_id) AS id FROM ledger_transactions WHERE starts_with(client_id, '$1_') GROUP BY xmin::text HAVING count(DISTINCT client_id) = 1),
    zero AS (SELECT min(answered_at) AS at FROM told) SELECT string_agg(s || 's:' || n, ' ' ORDER BY s) FROM (SELECT (answered_at - at) / 1000 AS s, count(*) AS n FROM told JOIN alone ON id = client_id CROSS JOIN zero GROUP BY 1) t"; }
batches() { sql -c "SELECT count(*) || ' batches, median ' || percentile_disc(0.5) WITHIN GROUP (ORDER BY n) FROM (SELECT count(DISTINCT client_id) AS n FROM ledger_transactions WHERE starts_with(client_id, '$1_') GROUP BY xmin::text) t"; }
build ledger-service ledger-reader
cp ledger-api/build/descriptors/main.protoset "$OUT/with_rules.protoset"
mkdir "$OUT/before"
git archive "$OLD" | tar -x -C "$OUT/before"
(cd "$OUT/before" && ./gradlew --quiet :ledger-service:bootJar)
start_the_database
start_the_report
round() { # <old|new> <with_rules|without_rules> <number>
    if [ "$2" = with_rules ]; then cp "$OUT/with_rules.protoset" ledger-api/build/descriptors/main.protoset; else cp load/without_rules.protoset ledger-api/build/descriptors/main.protoset; fi
    run "$1_$2_$3" one_currency 600 0 false
    echo "RESULT $1 ledger, tool $2, $3: $(saved_alone "$1_$2_$3") alone, $(batches "$1_$2_$3"), when: $(when_alone "$1_$2_$3")"
}
for ledger in new old new; do
    JARS=.
    [ "$ledger" = new ] || JARS=$OUT/before
    for port in 9190 9191; do start ledger-service "$port" ledger_service; done
    until_true writer
    run "warm_${ledger}_$SECONDS" through_a_bank 200 0 false
    for n in 1 2; do round "$ledger" "with_rules" "$SECONDS"; round "$ledger" "without_rules" "$SECONDS"; done
    kill "${pids[9190]}" "${pids[9191]}"; wait "${pids[9190]}" "${pids[9191]}" || true
done
