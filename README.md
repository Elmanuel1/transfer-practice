# transfer-practice

A practice project: a service that quotes, holds and moves money between accounts and through banks, on a double-entry
ledger. **Do not use it for real money.** It has no login, it does not check who sends a bank event, and it does not call
any bank. [NOTES.md](NOTES.md) lists what is missing.

[TASK.md](TASK.md) has the API, [NOTES.md](NOTES.md) the design and its sources, and [WALKTHROUGH.md](WALKTHROUGH.md) a
guide to the code.

Spring Boot, built with Gradle. Tests are Spock.

```bash
./gradlew :transfer-service:bootRun   # the API
./gradlew :scheduler:bootRun          # sends scheduled transfers on their day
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

Run `git config core.hooksPath .githooks` once after cloning.

## Modules

| Module | What it is |
|---|---|
| `ledger-model` | What an amount, an account balance and a ledger transaction are |
| `database` | The block that opens a database transaction, and the proof that one is open |
| `ledger-api` | The gRPC contract of the ledger, for writing and for reading, in `ledger.proto` |
| `ledger-service` | The app that records money: the ledger entries and the balances, in a database of its own. Only one instance writes, and a second one waits to take over. It speaks gRPC, and no app calls it yet |
| `ledger-reader` | The app that reads the ledger: the balances of a customer, and the entries for a statement. Any number of instances can run. It speaks gRPC, and no app calls it yet |
| `core` | The transfer rules, the ledger and the database code. It never runs alone |
| `transfer-service` | The app that customers and banks call |
| `scheduler` | The app that sends scheduled transfers on their payment date. It has no web server |
| `transfer-consumer` | The app that carries out what a transfer waits for, when a message from Kafka says that it waits. No transfer waits yet. It has no web server |
| `exchange-rates` | The app that fetches exchange rates and saves them. It has no web server |
| `metrics` | What an app needs to send metrics over OpenTelemetry: the libraries, the settings, and `Metrics`, which creates each one |
| `jobs` | Runs every class that implements `Job` on a timer, on one instance of the app at a time. It uses Redis |
| `retries` | Reads requests from Kafka, gives them to the `RequestHandler` of an app, and tries them again after each of its delays |
| `cache` | Short-lived copies of values in Redis. `Caches` creates a cache for one kind of value from a name, a time to keep and a format |
| `architecture` | Only tests: the layering rules, checked on all modules together |
| `load` | Only tests: the ledger under load, and what happens when its writer or its database fails. Not a Gradle module |

The apps use one PostgreSQL, and one Redis for copies of the exchange rates. `ledger-service` and `ledger-reader` share a PostgreSQL
database of their own. They have no login and no encryption yet, so they listen only on the machine they run on. `build.gradle` has what every module needs, and `<module>/build.gradle` what one needs.

## The databases

`ledger-service` and `ledger-reader` share a database, and the other apps share another one. Each database has its own migrations and its own
image, which creates and changes the tables, and exits:

| Database | Migrations | Image |
|---|---|---|
| transfers | `flyway/transfers` | `transfer-migrations` |
| ledger | `flyway/ledger` | `ledger-migrations` |

Both images come from `flyway/Dockerfile`: the official Flyway image with the SQL files of one database, and without the
parts for databases other than PostgreSQL. They take `FLYWAY_URL`, `FLYWAY_USER` and `FLYWAY_PASSWORD`.

The migrations and the apps are deployed separately, each on its own schedule. No app starts, stops or waits for a
migration. So two rules hold for every change of the tables:

- A migration keeps the version of the apps that is running working. It adds a table or a column first. A later migration
  removes the old one, when no running app uses it any more.
- An app that needs a new table or column is deployed after the migration that adds it.

```bash
docker build -t transfer-migrations -f flyway/Dockerfile flyway/transfers
docker build -t ledger-migrations -f flyway/Dockerfile flyway/ledger
```

Run each with the address and the user of its own database:

```bash
docker run --rm -e FLYWAY_URL -e FLYWAY_USER -e FLYWAY_PASSWORD ledger-migrations
```

Without Docker, the [Flyway command line](https://documentation.red-gate.com/flyway) reads the same three variables:

```bash
flyway -locations=filesystem:flyway/transfers migrate
flyway -locations=filesystem:flyway/ledger migrate
```

The users, their passwords and their permissions are created outside this repository. The migrations of each database
need a user that owns its tables, and no app may have its password. For the publication of the table `transfers`, that user also needs `CREATE` on the
database. PostgreSQL warns there while `wal_level` is not `logical`. Nothing reads the publication yet, so that does no harm. Each app needs a user of its own with only this:

| App | Read | Insert | Update |
|---|---|---|---|
| `transfer-service` | `users`, `accounts`, `balances`, `quotes`, `transfers`, `bank_events`, `ledger_transactions`, `ledger_entries`, `exchange_rates` | `quotes`, `transfers`, `bank_events`, `ledger_transactions`, `ledger_entries` | `balances` (`posted_balance`, `held_amount`), `transfers` (`status`, `return_received`, `reason_code`, `exchange_rate`, `received_amount`, `waiting_for`, `waiting_since`), `quotes` (`id`) |
| `scheduler` | `balances`, `quotes`, `transfers`, `exchange_rates` | `ledger_transactions`, `ledger_entries` | the same as `transfer-service` |
| `transfer-consumer` | `balances`, `quotes`, `transfers` | `ledger_transactions`, `ledger_entries` | the same as `transfer-service` |
| `exchange-rates` | `exchange_rates` | `exchange_rates` | none |
| `ledger-service` | `accounts`, `balances`, `ledger_transactions`, `ledger_entries`, `refused_payments` | `accounts`, `ledger_transactions`, `ledger_entries`, `refused_payments` | `balances` (`balance`) |
| `ledger-reader` | `accounts`, `balances`, `ledger_transactions`, `ledger_entries` | none | none |

`ledger-service` also needs `USAGE` on the sequence `outside_account_number`. No permission lets an app delete a row.

`transfer-consumer` also has a user in Kafka. It reads, makes and sends to the topic in `transfer-consumer.topic` and the ones for its retries, whose names
begin with the same name and `-retry-`, and changes their settings and number of partitions. It reads as the consumer groups `transfer-consumer`,
`transfer-consumer-retry-0` and `transfer-consumer-retry-1`.

No app changes the id of a quote. PostgreSQL asks for the right to update a column before it lets a user lock the row.
The tests of each app check that these permissions are enough, and `PermissionsSpec` that others are refused.

A new table is closed to the apps until its permissions are given, after the migration that adds it. An app that uses the
table is deployed after that.

## The load test of the ledger

`load/run.sh` starts PostgreSQL, two instances of `ledger-service` and two of `ledger-reader`. Many callers then pay, while the
writer is killed, its connection is cut, or the database stops. The test prints the speeds. It fails when a caller was told
that a payment is recorded and the ledger does not have it once, or when a balance is not what its entries say.

`load/lost_database.sh` adds a standby, a second PostgreSQL that receives everything the first one saves. It stops the standby, restarts
the first server while a payment waits, and loses the first server so that the standby takes over. It fails when a caller was told of a
payment that is gone. It also shows that payments are lost when `synchronous_standby_names` is empty.

They need Linux, Docker and Java 25, and take about 7 and 4 minutes. On GitHub they run when `load` changes, and by hand: Actions, Load test, Run workflow.

## The logs

Every app writes its log to the console, as plain text. In a deployment, this setting makes each line one JSON object:

```bash
LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs
```

A line about a transfer has its id in the field `transfer_id`, in every app. One search for the id shows the whole way of
the transfer. The apps leave names, addresses, account numbers at a bank, passwords and tokens out of their logs, also when
PostgreSQL refuses a row that has them.

`ledger-service` writes to the console on a thread of its own. When the console hangs, the ledger goes on, and drops the lines
that do not fit in memory. The tables still have every payment.

The [plan](.specs/ledger-service/decisions.md#the-dashboard) says what to show on a dashboard, and when to look.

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
| A coding rule: no `else`, no nested `if`, no swallowed exception, no SQL concatenation, no dead code | `config/pmd/rules.xml` |
| A layering, naming or dependency rule | `ArchitectureRulesSpec` |
| A production file over 200 lines | `gradle/file-size.gradle` |
| Line coverage of all modules together under 80% | `gradle/coverage.gradle` |
| Unused imports, trailing whitespace | `gradle/spotless.gradle` |

## The security scan

`.github/workflows/security-scan.yml` looks for known vulnerabilities, HIGH and CRITICAL, that have a fix. It scans the
libraries the apps ship and both images of the migrations, every day and when a pull request changes one of them. It is not
part of the build: a vulnerability published today does not turn an unrelated pull request red. A red scan needs a newer
library, or a newer Flyway image in `flyway/Dockerfile`. A new build of the image takes the newest Linux packages.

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
