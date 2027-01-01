# transfer-practice

A practice project: a service that quotes, holds and moves money between accounts and through banks, on a double-entry
ledger. **Do not use it for real money.** It has no login, and its banks are fictional. [NOTES.md](NOTES.md) lists what is missing.

[TASK.md](TASK.md) has the API, [NOTES.md](NOTES.md) the design and its sources, and [WALKTHROUGH.md](WALKTHROUGH.md) a
guide to the code.

Spring Boot, built with Gradle. Tests are Spock.

```bash
./gradlew :transfer-service:bootRun   # the API
./gradlew :scheduler:bootRun          # sends scheduled transfers on their day, and asks the ledger about late ones
./gradlew :transfer-consumer:bootRun  # carries out what transfers wait for, and needs Kafka, see NOTES.md
./gradlew :exchange-rates:bootRun     # fetches the exchange rates
./gradlew :ledger-service:bootRun      # records money, on port 9090
./gradlew :ledger-reader:bootRun       # reads the ledger, on port 9091
./gradlew test                        # tests and architecture rules
./gradlew spotlessApply               # fix imports and whitespace
./gradlew build                       # everything the pre-commit hook and CI check
```

The tests need Docker: they start a PostgreSQL and a Redis with Testcontainers.

The apps do not create the tables of their database, so [run its migrations](#the-databases) first.

The three transfer apps need the ledger. On one machine, these are the addresses:

```bash
export LEDGER_CLIENT_WRITER_TARGET=static://127.0.0.1:9090
export LEDGER_CLIENT_READER_TARGET=static://127.0.0.1:9091
```

`scheduler` and `transfer-consumer` also need the proxy of each bank, and each bank has a proxy of its own. Each call names its
bank, and a proxy refuses the calls for another one, so a wrong address pays nobody. The apps start and do their other work while a proxy is down:

```bash
export BANK_CLIENT_PARTNER_TARGET=static://127.0.0.1:9095
export BANK_CLIENT_NORTH_TARGET=static://127.0.0.1:9098
```

A customer has an account with the same id in both databases. The one of the transfers has the person and the bank, and the one of the ledger
has the balances.

Run `git config core.hooksPath .githooks` once after cloning.

## Modules

| Module | What it is |
|---|---|
| `ledger-model` | The currencies with their decimals, the banks, the id of a balance: an account and a currency, and the checks of what one app gets from another |
| `database` | The block that opens a database transaction, the proof that one is open, and `ConfirmedTransactionManager`, which counts a commit only once the standby has it. `DatabaseUrl` refuses a URL that has a password in the wrong place or changes a time limit, so the app does not start |
| `ledger-api` | The gRPC contract of the ledger, for writing and for reading, in `ledger.proto` |
| `ledger-service` | The app that records money: the ledger entries and the balances, in a database of its own. Only one instance writes, and a second one waits to take over. It speaks gRPC, and `transfer-service`, `transfer-consumer` and `scheduler` call it |
| `ledger-reader` | The app that reads the ledger: the balances of a customer, and the entries for a statement. Any number of instances can run. It speaks gRPC, and `transfer-service` calls it |
| `ledger-client` | Calls both apps of the ledger, once and with a time limit for each call, and stops calling one that is down. An app has the `metrics` module, imports `LedgerClientConfig` and `ledger-client.properties`, and gives the addresses in `LEDGER_CLIENT_WRITER_TARGET` and `LEDGER_CLIENT_READER_TARGET`. `transfer-service`, `transfer-consumer` and `scheduler` do |
| `core` | The transfer rules and their database code. It never runs alone |
| `transfer-service` | The app that customers call |
| `scheduler` | The app that sends scheduled transfers on their payment date, asks the ledger and the banks about transfers that wait for long, and takes the money that a bank sends back. It has no web server |
| `transfer-consumer` | The app that carries out what a transfer waits for, when a message from Kafka says that it waits. It has no web server |
| `exchange-rates` | The app that fetches exchange rates and saves them. It has no web server |
| `metrics` | What an app needs to send metrics over OpenTelemetry: the libraries, the settings, and `Metrics`, which creates each one |
| `jobs` | Runs every class that implements `Job` on a timer, on one instance of the app at a time. It uses Redis. An app can have no job |
| `retries` | Reads requests from Kafka, gives them to the `RequestHandler` of an app, and tries them again after each of its delays. An app can have several, each with a topic of its own. An app with a `ConfirmHandler` also gets a job that asks what became of the requests that wait for long |
| `cache` | Short-lived copies of values in Redis. `CacheFactory` creates a cache for one kind of value from a name, a time to keep and a format |
| `bank-client` | Calls the proxy of each bank, once and with a time limit for each call, and stops calling one that is down, while the others go on. An app has the `metrics` module, imports `BankProxyClientConfig` and `bank-client.properties`, and gives the address of each proxy in `BANK_CLIENT_PARTNER_TARGET` and `BANK_CLIENT_NORTH_TARGET`. `transfer-consumer` and `scheduler` do |
| `bank-payment` | What `transfer-consumer` and `scheduler` do for a transfer that waits for its bank: ask its proxy, and save the answer. An app has this module and imports `bank-payment.properties` |
| `circuit-breaker` | Stops calling a service that does not answer, and tests it again after a wait. `ServiceBreaker` has the metric and the log lines, and its caller says which results are no answer. `ledger-client`, `bank-client` and `bank-proxy` use it |
| `bank-api` | The gRPC contract between the transfer apps and the proxy of a bank, in `bank.proto` |
| `bank-proxy` | The library for the proxy of a bank: it saves a payment once, sends it to the bank, asks for its status until it is final, cancels it, takes the messages of the bank, and answers what became of it. It cannot run alone. The app of a bank imports `BankProxyConfig` and `bank-proxy.properties` |
| `fictional-bank-proxy` | The proxy of the fictional banks: how they talk, on top of `bank-proxy`. It runs once for each bank, with the name (`BANK_NAME`), the address, the two keys and the database of that bank, and two ports of its own: one for the transfer apps, and one for the messages of the bank. The bank itself is only in its tests |
| `architecture` | Only tests: the layering rules, checked on all modules together |
| `debezium` | The settings and the image of Debezium, which tells Kafka which transfers wait and which payments of a bank changed, and a test that breaks it. Not a Gradle module |
| `load` | Only tests: the ledger under load, and all apps under load while one part of the system fails. Not a Gradle module |

The apps use one PostgreSQL, and one Redis for copies of the exchange rates. `ledger-service` and `ledger-reader` share a PostgreSQL
database of their own. They have no login and no encryption yet, so they listen only on the machine they run on. `build.gradle` has what every module needs, and `<module>/build.gradle` what one needs.

## The databases

`ledger-service` and `ledger-reader` share a database, and the other apps share another one. The proxy of a bank has a database of its own,
on another PostgreSQL server, because the users below already need nearly all connections of one. Each database has its own migrations and its own
image, which creates and changes the tables, and exits:

| Database | Migrations | Image |
|---|---|---|
| transfers | `flyway/transfers` | `transfer-migrations` |
| ledger | `flyway/ledger` | `ledger-migrations` |
| each bank | `flyway/bank` | `bank-migrations` |

The images come from `flyway/Dockerfile`: the official Flyway image with the SQL files of one database, and without the
parts for databases other than PostgreSQL. They take `FLYWAY_URL`, `FLYWAY_USER` and `FLYWAY_PASSWORD`.

The migrations and the apps are deployed separately, each on its own schedule. No app starts, stops or waits for a
migration. So two rules hold for every change of the tables:

- A migration keeps the version of the apps that is running working. It adds a table or a column first. A later migration
  removes the old one, when no running app uses it any more.
- An app that needs a new table or column is deployed after the migration that adds it.

`transfer-consumer` and `scheduler` are deployed before the proxies when a call says something new. A proxy that does not know it yet ignores
it, and one that needs it, as the name of the bank, refuses a call without it. Going back is the other way round: the proxies first. The new instances of a proxy get calls within about 6 minutes, because
each connection to a proxy ends then (`spring.grpc.server.keepalive.connection.max-age`), and the caller asks for the addresses again. That needs a
target whose name gets the address of each new instance, such as `dns:///partner-proxy:9095`. A `static://` target always stays at the same address.

```bash
docker build -t transfer-migrations -f flyway/Dockerfile flyway/transfers
docker build -t ledger-migrations -f flyway/Dockerfile flyway/ledger
docker build -t bank-migrations -f flyway/Dockerfile flyway/bank
```

Run each with the address and the user of its own database:

```bash
docker run --rm -e FLYWAY_URL -e FLYWAY_USER -e FLYWAY_PASSWORD ledger-migrations
```

Without Docker, the [Flyway command line](https://documentation.red-gate.com/flyway) reads the same three variables:

```bash
flyway -locations=filesystem:flyway/transfers migrate
flyway -locations=filesystem:flyway/ledger migrate
flyway -locations=filesystem:flyway/bank migrate
```

The users, their passwords and their permissions are created outside this repository. The migrations of each database
need a user that owns its tables, and no app may have its password. The users for `transfers` and `bank` also need `CREATE` on
their database, for its publication. PostgreSQL warns there while `wal_level` is not `logical`, which [Debezium](#debezium) needs. Each app needs a user of its own with only this:

| App | Read | Insert | Update |
|---|---|---|---|
| `transfer-service` | `users`, `accounts`, `quotes`, `transfers`, `exchange_rates` | `quotes`, `transfers` | `transfers` (`status`, `return_received`, `reason_code`, `exchange_rate`, `received_amount`, `waiting_for`, `waiting_since`, `cancellation`) |
| `scheduler` | `quotes`, `transfers`, `exchange_rates` | none | the same as `transfer-service` |
| `transfer-consumer` | `quotes`, `transfers`, `users`, `accounts` | none | the same as `transfer-service` |
| `exchange-rates` | `exchange_rates` | `exchange_rates` | none |
| `ledger-service` | `accounts`, `balances`, `ledger_transactions`, `ledger_entries`, `refused_payments` | `accounts`, `ledger_transactions`, `ledger_entries`, `refused_payments` | `balances` (`balance`) |
| `ledger-reader` | `accounts`, `balances`, `ledger_transactions`, `ledger_entries` | none | none |
| the proxy of a bank | `payments`, `cancellation_requests`, `returns`, `bank_messages` | `payments`, `cancellation_requests`, `returns`, `bank_messages` | `cancellation_requests`, `payments` (`status`, `reason_code`, `cancelled_by`, `sends`, `first_sent_at`, `last_sent_at`, `next_call`, `next_call_at`, `claimed_until`, `returned_at`), `returns` (`confirmed_at`), `bank_messages` (`processed_at`, `try_again_at`) |

`ledger-service` also needs `USAGE` on the sequence `outside_account_number`. Only the proxy of a bank may delete, and only from `cancellation_requests`: a request of its own that never went to the bank, for a payment that the bank turns out to have.

`transfer-consumer` also has a user in Kafka. It reads, makes and sends to the topic in `transfer-consumer.topic`, the topic of each bank in `transfer-consumer.payment-topics.*`, and the ones for their retries, whose names
begin with the same name and `-retry-`, and changes their settings and number of partitions. It reads as the consumer groups `transfer-consumer`,
`transfer-consumer-retry-0` and `transfer-consumer-retry-1`.

The tests of each app check that these permissions are enough, and `PermissionsSpec` that others are refused.

A new table is closed to the apps until its permissions are given, after the migration that adds it. An app that uses the
table is deployed after that.

### The limits of each user

By default every user of PostgreSQL may connect to every database, use all connections, and take the lock that says which `ledger-service` is the writer. So one
wrong app could stop all payments. An administrator with superuser rights takes that away, once, before the apps start. `PermissionsSpec` of `ledger-service` runs
these same commands and checks what they allow. Change the names to your own.

How many connections each user can have:

```sql
ALTER ROLE ledger_service CONNECTION LIMIT 6;
ALTER ROLE ledger_reader CONNECTION LIMIT 50;
ALTER ROLE ledger_migrations CONNECTION LIMIT 3;
ALTER ROLE transfer_service CONNECTION LIMIT 12;
ALTER ROLE transfer_consumer CONNECTION LIMIT 9;
ALTER ROLE scheduler CONNECTION LIMIT 6;
ALTER ROLE exchange_rates CONNECTION LIMIT 3;
ALTER ROLE transfer_migrations CONNECTION LIMIT 3;
ALTER ROLE debezium CONNECTION LIMIT 4;
```

Together that is 96. PostgreSQL has 100 by default, and keeps 3 of them for superusers, so both databases fit on one server and none of these users can take the
connections of another. A user without a limit still can, so give one to every other user too, such as that of a monitoring tool, and raise `max_connections` for it.

| App | Connections of one instance | The limit is enough for |
|---|---|---|
| `ledger-service` | 1 | two instances, two more during a rollout, and connections of a stopped instance that still wait for the standby |
| `ledger-reader` | 5 | 10 instances |
| `transfer-service` | 4 | two instances, and one more during a rollout |
| `transfer-consumer` | 3 | the same |
| `scheduler` | 2 | the same |
| `exchange-rates` | 1 | the same |

For more instances, raise the limit first, and `max_connections` when the sum no longer fits. Otherwise the new instance gets no connection. When a whole machine
is lost, PostgreSQL can keep its connections for 2 hours, and they count. With `tcp_keepalives_idle = 60` it is about 12 minutes. Another size for an
app is `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`; `ledger-service` always has one.

On the server of a bank, each instance of the proxy has 10 connections. This is enough for two instances, and one more during a rollout:

```sql
ALTER ROLE bank_proxy CONNECTION LIMIT 33;
ALTER ROLE bank_migrations CONNECTION LIMIT 3;
ALTER ROLE debezium CONNECTION LIMIT 4;
REVOKE CONNECT ON DATABASE bank FROM PUBLIC;
GRANT CONNECT ON DATABASE bank TO bank_proxy, bank_migrations, debezium;
GRANT CREATE ON DATABASE bank TO bank_migrations;
```

Which database each user may connect to:

```sql
REVOKE CONNECT ON DATABASE ledger, transfers FROM PUBLIC;
GRANT CONNECT ON DATABASE ledger TO ledger_service, ledger_reader, ledger_migrations;
GRANT CONNECT ON DATABASE transfers TO transfer_service, transfer_consumer, scheduler, exchange_rates, transfer_migrations, debezium;
GRANT CREATE ON DATABASE transfers TO transfer_migrations;
```

Who may take a lock like that of the writer. Run this in the database `ledger`. Only the writer and the migrations need one:

```sql
DO $$
DECLARE
    lock_function regprocedure;
BEGIN
    FOR lock_function IN SELECT oid FROM pg_proc WHERE pronamespace = 'pg_catalog'::regnamespace AND proname LIKE '%advisory%' LOOP
        EXECUTE format('REVOKE EXECUTE ON FUNCTION %s FROM PUBLIC', lock_function);
        EXECUTE format('GRANT EXECUTE ON FUNCTION %s TO ledger_service, ledger_migrations', lock_function);
    END LOOP;
END $$;
```

It is one statement, so the writer never loses the right in between. As any other user than a superuser, PostgreSQL only warns and changes nothing. A new database
starts without it.

## Debezium

[Debezium Server](https://debezium.io/documentation/reference/stable/operations/debezium-server.html) reads the log of PostgreSQL, and sends the id of each
transfer that is saved and what it waits for to the topic `transfers.public.transfers`. `transfer-consumer` reads that topic. One process is enough.
Every new transfer is saved as waiting first. `transfer-service` then asks the ledger itself. When it gets no answer, only Debezium tells `transfer-consumer` to do it. Only
`transfer-consumer` gives a payment to the proxy of its bank, and moves the money after the answer. The same holds for a scheduled transfer on its day. So
Debezium, with its slot, and `transfer-consumer` have to run before `transfer-service` takes requests and before `scheduler` starts. A transfer that began to wait before the slot existed is
not sent until the job below saves it again.

The version without the proxies leaves a payment at a bank as a transfer that waits for nothing, and only its own `/bank-events` can finish it. This version has
no such endpoint. Starting the new apps again or reading the log of PostgreSQL again does not help. So before you update a database that holds transfers:

1. Stop the old `scheduler`, because it sends scheduled transfers to a bank. The new one sends them later.
2. Take no new transfers, but keep the old `transfer-service` running, because the banks report to it. Let it finish the open ones.
3. Stop every instance of the old version. One that still runs can leave another such transfer.
4. Check that this finds `0`. If not, start the old version again without its `scheduler`, and finish them.
5. Only then run the migration `V28`. It drops the table `bank_events`, and the old version does not work without it.

```sql
SELECT count(*) FROM transfers WHERE status IN ('PENDING', 'IN_PROGRESS') AND waiting_for IS NULL;
```

When a bank later returns a payment that the old version sent, its proxy does not know the payment. It moves no money and logs an `ERROR`, so a person has to give
the money back.

`transfer-consumer` tries a request 3 times within 4 minutes. For a new transfer, the call of the customer counts as the first of them. A job in
`scheduler` then asks the ledger every 5 minutes what became of each request that has waited for 5, until there is a final answer. When the ledger does not
have the request, the job sends it again, or rejects a new transfer that is older than 15 minutes. So a lost message solves itself. A person has to look when
`transfer.requests.overdue` is above 0: a request waited for longer than its limit, because an app is down or the ledger answers with an error. The log then has
an `ERROR` with the reason.

```bash
docker build -t debezium debezium
docker run --rm -e DATABASE_HOST -e DATABASE_USER -e DATABASE_PASSWORD -e KAFKA_BOOTSTRAP_SERVERS debezium
```

`DATABASE_PORT` is 5432, `DATABASE_NAME` is `transfers` and `DATABASE_SSLMODE` is `require` when they are not given. It ends with an error when Kafka is
away for more than 1 to 2 minutes, so whatever runs it has to start it again. `/q/health/ready` on port 8080 only says that it has started and has not ended. To
know whether it reads, look at [its slot](#the-disk-of-the-database).

Not set up yet, and needed before a deployment: `require` encrypts the connection to PostgreSQL, but does not check the certificate of the server. The connection
to Kafka has no TLS and no login.

### Before its first start

- PostgreSQL runs with `wal_level=logical`, and has the migrations.
- Its user in PostgreSQL has `LOGIN`, `REPLICATION` and `SELECT (id, waiting_for) ON transfers`. `REPLICATION` alone would also allow a copy of the whole server, and
  reading the changes of every database on it. So `pg_hba.conf` has these two lines above the others:

  ```
  hostssl  transfers        <user>  all  scram-sha-256
  host     all,replication  <user>  all  reject
  ```

  Keep its password as safe as the one of the owner of the tables: with it, one can read every change in the database `transfers`, not only the two columns.
- `transfer-consumer` has started once, because it makes the topic `transfers.public.transfers`. The topic `__debezium-heartbeat.transfers` is made by hand, with one
  partition. Every 10 seconds Debezium sends a message there, and with it tells PostgreSQL how far it is. Nothing reads it, so it can keep its messages for an hour.
- Its user in Kafka may write to these two topics, and needs nothing else.

### The disk of the database

PostgreSQL keeps its log until Debezium has sent it, in the slot `waiting_transfers`. A full disk stops every payment, so set a limit:

- `max_slot_wal_keep_size` is how much log a slot may keep: what the server writes in the longest time that Debezium may be down. Compare
  `pg_current_wal_lsn()` at the start and the end of a busy hour to know what it writes.
- PostgreSQL applies the limit only at a checkpoint. So the disk needs free room for the limit and 3 times `max_wal_size` more.
- Act when `active` stays false, or when `safe_wal_size` is less than half of the limit:

```sql
SELECT active, wal_status, safe_wal_size FROM pg_replication_slots WHERE slot_name = 'waiting_transfers';
```

### When the slot is lost

Past the limit `wal_status` is `lost`, and Debezium ends with "has been invalidated". A new slot starts at the present, so what was saved before it is not sent.
The order of these steps matters:

1. Remove the slot:

   ```sql
   SELECT pg_drop_replication_slot('waiting_transfers');
   ```

2. Start Debezium, and wait until this is true. A new slot is `active` before it is ready, and what is saved until then is not sent:

   ```sql
   SELECT active AND confirmed_flush_lsn IS NOT NULL FROM pg_replication_slots WHERE slot_name = 'waiting_transfers';
   ```

3. Save the transfers that wait again, so that they are sent. The user that owns the tables can do that:

   ```sql
   UPDATE transfers SET waiting_for = waiting_for WHERE waiting_for IS NOT NULL;
   ```

Step 3 never pays twice: `transfer-consumer` looks at the transfer first, and the ledger does each request once.

### A standby that takes over

The standby needs the slot too:

- It has `sync_replication_slots=on`, `hot_standby_feedback=on`, `primary_slot_name` with a physical slot of the main server, and a `dbname` in `primary_conninfo`.
- It has the same `wal_level`, `max_slot_wal_keep_size` and lines in `pg_hba.conf` as the main server. Without the limit its disk can fill after the takeover.
- The main server names that physical slot in `synchronized_standby_slots`. Debezium then sends nothing that the standby does not have, so it also waits while the
  standby is down, and its slot keeps log. If the standby does not come back, empty this setting.

Before a planned takeover this has to be true on the standby:

```sql
SELECT synced AND NOT temporary AND invalidation_reason IS NULL FROM pg_replication_slots WHERE slot_name = 'waiting_transfers';
```

After a takeover:

- `synchronized_standby_slots` on the new main server is empty, or names a slot that this server has. With any other name Debezium gets nothing, and only the log of
  PostgreSQL says so.
- If nobody ran the query before it, do steps 2 and 3 of a lost slot on the new main server. When the slot is missing there, a Debezium that
  runs stops with "Last recorded offset is no longer available on the server". One that starts makes a new slot and gives no error.

### When Kafka is lost

When Kafka comes back without its topics, every transfer that waits is still in the database. Do these steps in this order:

1. Make the topic for the heartbeat of each Debezium, such as `__debezium-heartbeat.transfers`. Debezium stops when it is missing.
2. Restart every `transfer-consumer`. It makes its topics when it starts, and only then.
3. Start each Debezium again.

The jobs of `scheduler` send again what waited in the topics, and ask each bank proxy for the results. A new transfer that is older than 15 minutes, and that the ledger does not have, is rejected.

### When the publication changes

The publication `waiting_transfers`, or `payment_status` for a bank, says which table Debezium reads. A Debezium that runs goes on running when it is wrong:

- **The table is not in it:** Debezium leaves the changes out. Add the table again, then do step 3 of a lost slot.
- **It was removed and made again:** Debezium tries again for ever and sends nothing. The log of PostgreSQL has the error. Stop Debezium, because
  a slot in use cannot be removed, and do all steps of a lost slot.

A Debezium that starts without the publication ends, with "Publication autocreation is disabled".

### The database of a bank

The database of each bank proxy needs a Debezium of its own, with the same image and other settings. It sends the id and the status of each payment that changed, and never a name
or an account number. For `PARTNER`:

| Setting | Value |
|---|---|
| `DATABASE_NAME` | the database of the bank |
| `PUBLICATION`, `SLOT` | `payment_status` |
| `TABLE` | `public.payments` |
| `COLUMNS` | `public.payments.id,public.payments.status` |
| `TOPIC_PREFIX` | `partner`, or `north` for the other bank |

The topic is then `partner.public.payments`, and the one for the heartbeat `__debezium-heartbeat.partner`. `transfer-consumer` makes the first one when it starts, and the second one is made by hand. Its user in PostgreSQL has
`SELECT (id, status) ON payments`. All that is written above holds for this slot too, with its own name. After a lost slot, step 3 is:

```sql
UPDATE payments SET status = status WHERE next_call_at IS NULL;
```

It takes every payment with a result, because money can come back long after a payment was made. When there are many, do it in parts, by `created_at`.

### The Debezium test

`debezium/test.sh` uses a real PostgreSQL, Kafka and Debezium: each of them crashes or stops, the slot or the publication is lost, the disk
is full, and a standby takes over. At the end `transfer-consumer` and a real `ledger-service` carry out every transfer that waits. `debezium/test.sh bank`
runs the same cases with the database of a bank, without the full disk and that end. A Kafka that comes back empty is a case of [the fault test](#the-fault-test). It needs Linux, Docker and Java 25. On GitHub it runs when `debezium` or the migrations
change, and by hand: Actions, Debezium test, Run workflow.

## The load test of the ledger

`load/run.sh` starts PostgreSQL, two instances of `ledger-service` and two of `ledger-reader`. Many callers then pay, while the
writer is killed, its connection is cut, or the database stops. The test prints the speeds. It fails when a caller was told
that a payment is recorded and the ledger does not have it once, or when a balance is not what its entries say.

`load/lost_database.sh` adds a standby, a second PostgreSQL that receives everything the first one saves. It stops the standby, restarts
the first server while a payment waits, and loses the first server so that the standby takes over. It fails when a caller was told of a
payment that is gone. It also shows that payments are lost when `synchronous_standby_names` is empty.

They need Linux, Docker and Java 25, and take about 7 and 4 minutes. On GitHub they run when `load` changes, and by hand: Actions, Load test, Run workflow.

## The fault test

`load/faults.sh` starts every app with PostgreSQL, Redis, Kafka and Debezium, and the proxy of `PARTNER` with a fictional bank and a Debezium of its own. New customers come at a fixed rate and ask for a quote and a transfer, and some of them cancel it. It breaks one
thing under that load, repairs it, and waits until every transfer is done. Nobody has to look at the result. It fails when:

- a transfer has another end than its kind must have, or still waits 2 minutes after the repair;
- the ledger moved more or less money than that end says, or moved it twice;
- a customer got no answer, or was told something that is not true;
- a customer had to ask again, although the fault does not touch the answers;
- the bank got a payment twice, Kafka was not told of its result, the money of a payment that the bank made went back, or a customer paid for one that it did not make.
- an alert of [ALERTS.md](ALERTS.md) that belongs to the fault does not go off, or one goes off when nothing is broken.

| Fault | What happens |
|---|---|
| `none` | Nothing. Shows the normal times, and that the check finds each kind of error |
| `ledger_killed` | `ledger-service` dies |
| `answers_late` | The ledger moves the money, but its answers come too late |
| `ledger_reader_killed` | `ledger-reader` dies, so there are no quotes |
| `kafka_killed`, `debezium_killed`, `redis_killed` | One of them dies |
| `kafka_lost` | Kafka comes back empty: no topics, and nothing about what was read |
| `kafka_denied` | Kafka refuses to let `transfer-consumer` read, and then allows it again |
| `database_killed` | PostgreSQL dies, with all databases |
| `transfer_service_killed`, `transfer_consumer_killed` | The app dies |
| `confirmed_late` | Nobody asks for more than 5 minutes whether the money was taken. Money for a bank comes back |
| `ledger_frozen` | The `ledger-service` that writes does nothing for 40 seconds, but does not die. Another instance takes over, and the first one must not write when it goes on |
| `network_cut` | Nothing arrives between the apps and PostgreSQL, and nobody gets an error |
| `payment_day` | Some payments are for a later day. The day comes while `scheduler` is dead |
| `update` | A new instance of every app starts beside the one of the version before, and the old ones stop. The migrations ran first. The proxy is replaced last, and its one instance may be silent for a while |
| `bank_proxy_killed` | The proxy of the bank dies |
| `bank_slow` | The bank takes each payment, but its answers come too late |
| `bank_down` | Nobody can connect to the bank |
| `bank_messages_lost` | The bank cannot connect to the proxy. It says only once that it paid, so the proxy has to ask |

A fault lasts 20 seconds, apart from `confirmed_late` and `ledger_frozen`. The version before is the one of `origin/main`, or of the branch in `BASE`, and on `main` the commit before. The apps have their normal settings, but wait for less long before they try again.
They send their metrics every 5 seconds to an OpenTelemetry collector. The limits of the alerts are shorter here too, see `load/alerts.sql`.

```bash
load/faults.sh ledger_killed
```

Without a name it runs all of them, one after the other. `RATE` is the number of new transfers in a second, 20 without it, and 5 for `confirmed_late`. It needs Linux, Docker and Java 25. On GitHub each fault
has its own job. They run every night, when an app, a migration or the test changes, and by hand: Actions, Fault test, Run workflow. The summary of a run has a table with the times.

## The logs

Every app writes its log to the console, as plain text. In a deployment, this setting makes each line one JSON object:

```bash
LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs
```

A line about a transfer has its id in the field `transfer_id`, in every app. One search for the id shows the whole way of
the transfer. The apps leave names, addresses, account numbers at a bank, passwords and tokens out of their logs, also when
PostgreSQL refuses a row that has them. There is one exception: when a message of a bank cannot be read, the log of its proxy has the
full error, and that can quote the message. With `DEBUG`, this is also so for a response of the bank.

`ledger-service` writes to the console on a thread of its own. When the console hangs, the ledger goes on, and drops the lines
that do not fit in memory. The tables still have every payment.

The [plan](.specs/ledger-service/decisions.md#the-dashboard) says what to show on a dashboard, and when to look. [ALERTS.md](ALERTS.md) says when to call somebody, and
how to repair what broke.

| Level | Means |
|---|---|
| `ERROR` | A person must act |
| `WARN` | Handled, but worse than normal |
| `INFO` | One line for each event of the business, or change of state |
| `DEBUG` | The inside of an app, off by default |

An amount next to the id of a transfer can be traced to a person. So only the people who run the apps may read the logs, and
the deployment deletes them after a set time.

## What fails the build

| Check | Where |
|---|---|
| A dependency version or artifact that is not locked and checksummed | `gradle.lockfile` in each module, `gradle/verification-metadata.xml` |
| A possible null dereference | `gradle/nullaway.gradle` |
| A call to an API marked for removal | `gradle/removal-warnings.gradle` |
| A coding rule: no `else`, no nested `if`, no swallowed exception, no SQL concatenation, no dead code, no plural class name, a field that holds a repository, service or client named after its class | `config/pmd/rules.xml` |
| A `default` in a `switch` of the library for the proxies, so a new state cannot be forgotten | `config/pmd/no-default.xml` |
| A layering, naming or dependency rule | `ArchitectureRulesSpec` |
| A production file over 200 lines | `gradle/file-size.gradle` |
| 60 tokens or more of production code that are written twice, in one module or in two | `RepeatedCodeSpec` |
| Line coverage of all modules together under 80% | `gradle/coverage.gradle` |
| Unused imports, trailing whitespace | `gradle/spotless.gradle` |

## The security scan

`.github/workflows/security-scan.yml` looks for known vulnerabilities, HIGH and CRITICAL, that have a fix. It scans the
libraries the apps ship, both images of the migrations and the one of Debezium, every day and when a pull request changes one of them. It is not
part of the build: a vulnerability published today does not turn an unrelated pull request red. A red scan needs a newer
library, or a newer image or archive in `flyway/Dockerfile` or `debezium/Dockerfile`. A new build of the image takes the newest Linux packages.

## Add or change a dependency

Put the version in `gradle/libs.versions.toml`, use the `libs.*` alias in the `build.gradle` of the module, then rewrite the
lockfiles and checksums and commit them:

```bash
GRADLE_USER_HOME="$(mktemp -d)" ./gradlew --no-daemon resolveAndLockAll testClasses build -x test -x coverageReport -x coverageVerification --write-locks --write-verification-metadata sha256
```

The empty Gradle home matters: Gradle leaves artifacts that are already cached out of the checksums, and CI then fails.

`protoc` and `protoc-gen-grpc-java` are programs, with one file for each platform, and Gradle records only the file of your own.
After a change of their versions, add the checksums of the Linux and macOS files too. Neither may be newer than the library
that Spring Boot manages.
