#!/usr/bin/env bash
# Runs the ledger with a standby of its database, and loses one of the two while callers pay. Fails when a payment that a
# caller was told of is gone. Needs Linux, Docker and Java 25.
set -euo pipefail
cd "$(dirname "$0")/.."

CALLERS=${CALLERS:-200}
OUT=$PWD/build/load
# shellcheck source=load/common.sh
source load/common.sh
# Another instance must become the writer well within this time.
WAIT_SECONDS=30

standby() { sql_on "$SECOND" "$SECOND_PORT" "$@"; }
receive_from() { standby -c "ALTER SYSTEM SET primary_conninfo = '$1'" -c 'SELECT pg_reload_conf()' > /dev/null; }
first_server() { receive_from "host=127.0.0.1 port=$FIRST_PORT user=postgres"; }
until_standby_is_gone() { until_true is_true 'SELECT count(*) = 0 FROM pg_stat_replication'; }
until_standby_is_back() { until_true is_true "SELECT count(*) = 1 FROM pg_stat_replication WHERE state = 'streaming'"; }
wait_for_standby() { sql -c "ALTER SYSTEM SET synchronous_standby_names = '$1'" -c 'SELECT pg_reload_conf()' > /dev/null; }
a_commit_waits() { is_true "SELECT count(*) > 0 FROM pg_stat_activity WHERE application_name = 'ledger-writer' AND wait_event = 'SyncRep'"; }

start_all() { # <name of the standby that a commit waits for, or nothing>
    stop_apps
    docker rm -fv "$FIRST" "$SECOND" > /dev/null 2>&1 || true
    docker volume rm "$SECOND" > /dev/null 2>&1 || true
    SERVER=$FIRST
    PORT=$FIRST_PORT
    start_the_database
    # Before the copy, so that the standby has the same setting.
    wait_for_standby "$1"
    docker run --rm --user postgres --network host -v "$SECOND:/var/lib/postgresql/data" "$POSTGRES" \
        pg_basebackup -h 127.0.0.1 -p "$FIRST_PORT" -U postgres -D /var/lib/postgresql/data --write-recovery-conf --checkpoint=fast
    docker run -d --name "$SECOND" --network host --memory 2g --shm-size 256m -v "$SECOND:/var/lib/postgresql/data" "$POSTGRES" \
        -p "$SECOND_PORT" -c listen_addresses=127.0.0.1 -c cluster_name=standby -c wal_retrieve_retry_interval=500ms > /dev/null
    until_standby_is_back
    for port in 9190 9191; do start ledger-service "$port" ledger_service; done
    until_true writer
}

# The standby receives nothing for 2 seconds, and then the first server is gone for good.
lose_the_first_server() {
    receive_from ''
    until_standby_is_gone
    stopped=$(now)
    sleep 2
    lost=$(now)
    docker kill "$FIRST" > /dev/null
    SERVER=$SECOND
    PORT=$SECOND_PORT
    # Only on a server that takes over: it has no standby of its own to wait for.
    wait_for_standby ''
    sql -c 'SELECT pg_promote()' > /dev/null
    broken "$stopped" "$lost"
}

stop_the_standby() {
    docker stop "$SECOND" > /dev/null
    until_standby_is_gone
    stopped=$(now)
    sleep 5
    back=$(now)
    docker start "$SECOND" > /dev/null
    until_standby_is_back
    broken "$stopped" "$back"
}

pay_during() { # <name> <what breaks>
    sql -c 'TRUNCATE told, breaks'
    start_callers "$1" through_a_bank "$CALLERS" 0 false 40s
    sleep 10
    "$2"
    wait_for_callers "$1"
    check_breaks "$1" 1
    report "$1"
}

# The first 300 ms do not count: an answer can still be on its way.
told_without_a_standby() { sql -c "SELECT count(*) FROM told JOIN breaks ON told.answered_at BETWEEN started_at + 300 AND broken_at WHERE outcome = 'OUTCOME_RECORDED'"; }

all_is_right() { # <name>
    told=$(told_without_a_standby)
    [ "$told" = 0 ] || fail "$1: $told callers were told of a payment that only one server had"
    problems=$(check) || fail "the check of $1 did not run"
    [ -z "$problems" ] || fail "$1: $(head -n 20 <<< "$problems")"
}

build ledger-service ledger-reader
start_the_report

start_all standby
pay_during standby_stops stop_the_standby
all_is_right standby_stops

# A payment waits for the standby while the first server restarts. After that the server has the payment, and the caller
# repeats it.
receive_from ''
until_standby_is_gone
start_callers repeat one_currency 1 0 false 1s
until_true a_commit_waits
payments="FROM ledger_transactions WHERE client_id LIKE 'repeat\_%'"
is_true "SELECT count(*) = 0 $payments" || fail 'others saw a payment that still waited for the standby'
docker kill "$FIRST" > /dev/null
docker start "$FIRST" > /dev/null
until_true is_true "SELECT count(*) = 2 $payments"
until_true a_commit_waits
sleep 3
[ ! -s "$OUT/repeat.tsv" ] || fail 'a caller was told of a payment that only one server had'
first_server
wait "$callers" || fail 'k6 failed in repeat'
[ "$(cut -f1,8 "$OUT/repeat.tsv")" = "$(printf 'pay\tOUTCOME_RECORDED')" ] || fail "the repeated payment got: $(cat "$OUT/repeat.tsv")"
is_true "SELECT count(*) = 2 $payments" || fail 'the repeated payment is not there once'

start_all standby
pay_during lost_database lose_the_first_server
all_is_right lost_database

# Without the wait for the standby, payments must be lost, or the case above proves nothing.
start_all ''
pay_during lost_database_without_waiting lose_the_first_server
[ "$(told_without_a_standby)" -gt 0 ] || fail 'nobody was told of a payment that only one server had'
gone=$(sql < load/wrong_answers.sql | grep -c 'not recorded as asked' || true)
[ "$gone" -gt 0 ] || fail 'no payment was lost without the wait for the standby'

tee -a "$OUT/report.md" <<NOTES

With the wait for the standby, no payment was lost. Without it, $gone movements of payments that callers were told of were gone.
NOTES
