# What the load tests share: the servers, the apps and the callers. Each test sources it, from the root of the
# repository, after it has set OUT to the folder for its files. That folder is emptied first.
# shellcheck shell=bash

POSTGRES=postgres:17-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325
K6=grafana/k6:2.4.0@sha256:d41bb79cd8de5a7ad619b53570e3712633e8bff0937010a5c6c57a4747e7a276
FIRST=ledger-load-postgres
SECOND=ledger-load-standby
CLIENTS=ledger-load-k6
FIRST_PORT=55432
SECOND_PORT=55433
declare -A pids=()
containers=("$CLIENTS" "$FIRST" "$SECOND")

# The server that takes writes.
SERVER=$FIRST
PORT=$FIRST_PORT
# Where an app that starts finds its jar and the ledger. A test can change them.
JARS=.
LEDGER_SERVERS=127.0.0.1:$FIRST_PORT,127.0.0.1:$SECOND_PORT
METRICS=(--management.otlp.metrics.export.enabled=false)

# shellcheck source=load/wait.sh
source load/wait.sh
sql_on() { docker exec -i "$1" psql -h 127.0.0.1 -p "$2" -U postgres -d ledger -v ON_ERROR_STOP=1 -qtA "${@:3}"; }
sql() { sql_on "$SERVER" "$PORT" "$@"; }
is_true() { [ "$(sql -c "$1")" = t ]; }

stop_apps() {
    [ "${#pids[@]}" = 0 ] || kill "${pids[@]}" 2> /dev/null || true
    # A frozen one stops only once it runs again.
    [ "${#pids[@]}" = 0 ] || kill -CONT "${pids[@]}" 2> /dev/null || true
    # The next ones need the same ports.
    [ "${#pids[@]}" = 0 ] || wait "${pids[@]}" 2> /dev/null || true
}

show_logs() {
    tail -n 30 "$OUT"/*.log || true
    for container in "${containers[@]}"; do
        echo "==> $container <=="
        # Kafka says why it stops long before its last lines.
        docker logs "$container" 2>&1 | grep -m 5 -A 5 -E 'ERROR|FATAL' || true
        docker logs --tail 30 "$container" 2>&1 || true
    done
}

stop_all() {
    status=$?
    [ "$status" = 0 ] || show_logs
    stop_apps
    docker rm -fv "${containers[@]}" > /dev/null 2>&1 || true
    docker volume rm "$SECOND" > /dev/null 2>&1 || true
}
# Another run on this machine has the same ports, containers and files, and this one would remove them.
exec 9> /tmp/ledger-load-test.lock
flock --nonblock 9 || fail 'another load test runs on this machine'
trap stop_all EXIT

build() { # <app>...
    local tasks=("${@/#/:}")
    rm -rf "$OUT"
    mkdir -p "$OUT"
    ./gradlew --quiet "${tasks[@]/%/:bootJar}"
    docker build --quiet -t ledger-migrations -f flyway/Dockerfile flyway/ledger > /dev/null
}

start_the_database() { # [setting of PostgreSQL...]
    docker run -d --name "$FIRST" --network host --memory 2g --shm-size 256m -e POSTGRES_HOST_AUTH_METHOD=trust -e POSTGRES_DB=ledger \
        "$POSTGRES" -p "$FIRST_PORT" -c listen_addresses=127.0.0.1 -c wal_keep_size=1GB "$@" > /dev/null
    until_true sql -c 'SELECT 1'
    docker run --rm --network host -e FLYWAY_URL="jdbc:postgresql://127.0.0.1:$FIRST_PORT/ledger" -e FLYWAY_USER=postgres ledger-migrations > /dev/null
    sql < load/setup.sql
}

start() { # <app> <port> <user>
    # The one with its version, and not the plain one or the one with test classes.
    jar=$(ls "$JARS/$1/build/libs/$1"-*[0-9].jar)
    SPRING_DATASOURCE_URL="jdbc:postgresql://$LEDGER_SERVERS/ledger" SPRING_DATASOURCE_USERNAME=$3 \
        java -Xmx512m -jar "$jar" --spring.grpc.server.port="$2" "${METRICS[@]}" \
        >> "$OUT/$1-$2.log" 2>&1 &
    pids[$2]=$!
    until_true bash -c "echo > /dev/tcp/127.0.0.1/$2"
}

# The process whose connection has the lock.
writer() {
    port=$(sql -c "SELECT client_port FROM pg_locks JOIN pg_stat_activity USING (pid) WHERE locktype = 'advisory' AND granted")
    [ -n "$port" ] && ss -tnpH "sport = :$port" | grep -o 'pid=[0-9]*' | cut -d= -f2
}
now() { date +%s%3N; }
broken() { sql -c "INSERT INTO breaks VALUES ($1, $2)"; } # <just before it> <when it was broken>

check() {
    sql < load/wrong_answers.sql && sql < ledger-service/src/testFixtures/resources/wrong_books.sql
}

start_callers() { # <name> <payments> <callers> <readers> <bad requests> <duration>
    : > "$OUT/$1.tsv"
    docker run --rm --name "$CLIENTS" --network host --memory 2g --user "$(id -u)" -v "$PWD/load:/load:ro" -v "$OUT:/out" \
        -v "$PWD/ledger-api/build/descriptors:/descriptors:ro" -e NAME="$1" -e PAYMENTS="$2" -e CALLERS="$3" -e READERS="$4" \
        -e BAD_REQUESTS="$5" -e DURATION="$6" "$K6" run --quiet --log-format raw --console-output "/out/$1.tsv" /load/callers.js \
        > "$OUT/$1-k6.log" 2>&1 &
    callers=$!
}

wait_for_callers() { # <name>
    wait "$callers" || fail "k6 failed in $1"
    until_true sql -c 'SELECT 1'
    sql -c 'COPY told FROM STDIN' < "$OUT/$1.tsv"
    is_true "SELECT count(*) > 1000 FROM told WHERE asked <> 'read'" || fail "$1 made too few payments to prove anything"
}

check_breaks() { # <name> <how many>
    is_true "SELECT count(*) = $2 FROM breaks" || fail "$1 did not break $2 times"
    idle=$(sql < load/breaks_without_load.sql) || fail "the check of what broke in $1 did not run"
    [ -z "$idle" ] || fail "$1 broke something while nobody paid"
}

start_the_report() {
    cat > "$OUT/report.md" <<'TABLE'
| Case | What | Answers | In a second | 95% within, ms | Later than 200 ms | More than one call | Longest wait, ms | Longest pause, ms |
|---|---|---|---|---|---|---|---|---|
TABLE
}

report() { sql -v name="$1" < load/report.sql | tee -a "$OUT/report.md"; } # <name>
