# Dependencies: the ledger as its own service

All pages were read on 2026-12-23. `VERIFIED` has a published page or a test that was run. `ACCEPTED RISK` is accepted when this plan is, and names the
signal that reopens it. *Probe* is the test described at the end.

## Debezium 3.8

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 1a | It supports PostgreSQL 17 | [Releases](https://debezium.io/releases/): tested with PostgreSQL 15 to 19 | VERIFIED |
| 1b | It can send a message twice after a crash | [FAQ](https://debezium.io/documentation/faq/): "Consumers should always anticipate some duplicate events" | VERIFIED |
| 1c | Saving a row again without a change sends a message | Not stated on the [connector page](https://debezium.io/documentation/reference/stable/connectors/postgresql.html). Probe: yes | VERIFIED |
| 1d | Columns that are not published stay in the database | Probe: a publication with a column list, a user who may read only those columns, and `column.include.list` | VERIFIED |
| 1e | With such a user the first snapshot must not read the table | Probe: without `column.include.list` and `snapshot.mode=no_data`, it stopped with "permission denied for table transfers" | VERIFIED |
| 1f | Nothing is lost while it is down | Connector page: slots "retain all WAL entries that are required for Debezium even during Debezium outages". Probe: a row saved while it was killed arrived | VERIFIED |
| 1g | After a long Kafka outage it needs a restart | Not documented on the [server page](https://debezium.io/documentation/reference/stable/operations/debezium-server.html). Probe: past the producer's time limit the process exits with 1. Started again, it sent the missed row | VERIFIED |
| 1h | Its slot can fill the disk of the database | The slot keeps all log, see 1f. [PostgreSQL](https://www.postgresql.org/docs/current/runtime-config-replication.html): `max_slot_wal_keep_size` has no limit by default | ACCEPTED RISK. Signal: size of the kept log |
| 1i | On a quiet database the slot still moves on | Connector page: `heartbeat.interval.ms` is `0`, so off. The plan turns it on | VERIFIED |
| 1j | One process is enough | Connector page: it "always uses a single task". The estimate below needs 400 small messages a second | ACCEPTED RISK. Signal: `MilliSecondsBehindSource` |
| 1k | A lost slot loses changes | Connector page: "silent data loss". The rows still wait, so the job of manual confirm finds them after 5 minutes | ACCEPTED RISK. Signal: age of the oldest step |
| 1l | Its health can be checked | Server page: `/q/health` | VERIFIED |

## Kafka 4.4 and Spring Kafka 4.2.1

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 2a | An accepted message survives the loss of one broker | [Broker settings](https://kafka.apache.org/44/configuration/broker-configs/): needs 3 copies, `acks=all` and `min.insync.replicas=2`. The default minimum is 1 | VERIFIED |
| 2b | A retry waits without blocking other transfers | [Retry topics](https://docs.spring.io/spring-kafka/reference/retrytopic/how-the-pattern-works.html): one topic per delay. A retry is never early, and can be late | VERIFIED |
| 2c | Losing the order is safe | The same page: the order is lost. The consumer reads the row before each try (L8) | VERIFIED |
| 2d | The delays can be 10 s, 30 s, 1 min and 2 min | [Features](https://docs.spring.io/spring-kafka/reference/retrytopic/features.html): no list of delays, but "you can also provide a custom `BackOff` implementation" | VERIFIED |
| 2e | A failure after the last try is not lost | [DLT strategies](https://docs.spring.io/spring-kafka/reference/retrytopic/dlt-strategies.html): by default "the record is forwarded back to the DLT topic" | VERIFIED |
| 2f | A message is done only after it was handled | [Containers](https://docs.spring.io/spring-kafka/reference/kafka/receiving-messages/message-listener-container.html): `RECORD` commits "when the listener returns". The default is `BATCH` | VERIFIED |
| 2g | Retry topics get enough copies | Features: "autocreated with one partition and a replication factor of -1". The plan sets the partitions | VERIFIED |

## gRPC 1.84.1 and Spring gRPC 1.1.2, as managed by Spring Boot 4.2.1

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 3a | We set the deadline ourselves | [Deadlines](https://grpc.io/docs/guides/deadlines/): "By default, gRPC does not set a deadline". No setting for a default is documented by [Spring Boot](https://docs.spring.io/spring-boot/reference/io/grpc.html) | VERIFIED |
| 3b | After a deadline the work can still be done | [Status codes](https://grpc.io/docs/guides/status-codes/), and [cancellation](https://grpc.io/docs/guides/cancellation/): no "mechanism to interrupt the application-provided server handler" | VERIFIED |
| 3c | Retries can be turned off | [Retry](https://grpc.io/docs/guides/retry/): on by default, without a policy, and can be disabled per channel | VERIFIED |
| 3d | A long ledger list must be streamed | [grpc-java](https://grpc.github.io/grpc-java/javadoc/io/grpc/ManagedChannelBuilder.html): a message is at most 4 MiB by default | VERIFIED |
| 3e | One channel is reused | [Performance](https://grpc.io/docs/guides/performance/): "Always re-use stubs and channels when possible" | VERIFIED |
| 3f | A stopping server can cut off a call | Not documented on the Spring Boot and Spring gRPC pages. To the caller it is a missing answer, which L3 and L9 handle | VERIFIED |
| 3g | Fields can be added later | [Protobuf](https://protobuf.dev/best-practices/dos-donts/): never reuse a field number, and start each enum with an unspecified value | VERIFIED |
| 3h | 200 ms is long enough to start with | [AWS](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/): choose "an acceptable rate of false timeouts (such as 0.1%)", and use that percentile of the measured time. Nothing is measured yet. At an estimated 5 ms per step, 200 ms leaves room for about 40 steps in a row on one balance. A deadline that is too short is safe: the customer gets `PENDING`, and the step is repeated | ACCEPTED RISK. Signal: share of requests without an answer above 0.1%. The setting then follows the measured p99.9 |

## Bank cutoff

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 6a | A payment after the last cutoff of a day counts for the next bank day | [UCC 4A-106](https://www.law.cornell.edu/ucc/4A/4A-106): the bank "may treat the payment order" as received on the next funds-transfer business day. Each bank sets its own times, so they are settings | VERIFIED |
| 6b | Batched and instant systems differ | Canada: [Rule F1](https://www.payments.ca/sites/default/files/f1eng.pdf) has three exchange deadlines on business days, 09:30, 16:30 and 21:00 ET. The [Real-Time Rail](https://www.payments.ca/canada-launches-real-time-rail-bringing-247-payment-infrastructure-national-economy) runs all day, every day | VERIFIED |

## PostgreSQL 17

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 4a | No transaction or foreign key covers both databases | [Overview](https://www.postgresql.org/docs/current/manage-ag-overview.html): databases "are isolated from each other" | VERIFIED |
| 4b | A user who locks a row needs an update right | [SELECT](https://www.postgresql.org/docs/current/sql-select.html): `FOR UPDATE` needs `UPDATE` on at least one column | VERIFIED |
| 4c | The migrations create the publication | [CREATE PUBLICATION](https://www.postgresql.org/docs/current/sql-createpublication.html): the creator must own the table | VERIFIED |
| 4d | The published columns include the primary key | [Column lists](https://www.postgresql.org/docs/current/logical-replication-col-lists.html): "must include the table's replica identity columns" | VERIFIED |
| 4e | Two steps cannot block each other forever | [Locking](https://www.postgresql.org/docs/current/explicit-locking.html): lock in one order. The balances are locked in the order of account and currency | VERIFIED |
| 4f | A transfer lock also locks its quote | `findByIdForUpdate` joins both tables, and 4b holds for each. Every app that locks a transfer gets the one-column right on `quotes` | VERIFIED |

H2, the database of most tests, has no logical log. Debezium is therefore tested on PostgreSQL only.

## Flyway 12.11.0

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 5a | It can use another user than the app | [Spring Boot](https://docs.spring.io/spring-boot/how-to/data-initialization.html): `spring.flyway.user` and `spring.flyway.url` | VERIFIED |

## Size

No traffic numbers exist. The estimate assumes 100 new transfers a second at the peak, all sent by a bank.

| What | Per transfer | At 100 a second |
|---|---|---|
| Ledger calls that change money | 2: `HOLD`, `POST` | 200 calls a second |
| Row changes, so Kafka messages. The consumer skips the 2 without a step | 4: created, answered, bank event, answered | 400 messages, about 0.4 MB a second |
| Ledger rows | 2 transactions, 6 entries, about 2 KB | about 17 GB a day if the peak lasted all day |

- **First limit:** the disk of the ledger database. Rows are never deleted, so splitting the table by month comes first.
- **One busy customer:** the steps of one balance run one after the other. At 5 ms each, that is about 200 a second.
- **An outage of one hour:** each of the 100 new transfers a second gets 5 tries, one of them in its request, so 500 calls a second. That
  does not grow with the length of the outage. The job makes one failing call in each run. Afterwards about 360,000
  transfers are in manual confirm, which is 3,600 calls of 100. At an estimated 10 ms for each transfer, to ask and to
  save, that takes about an hour. Several calls at once are the next step if that is too slow.

## Probe

Run on 2026-12-23 with PostgreSQL 17, Kafka 3.9.1 and Debezium Server 3.3.1. The plan uses Debezium 3.8 and Kafka 4.4, so
pull request 8 repeats each case as a test on those versions.

| Case | Result |
|---|---|
| Insert, then an update that sets the same value, then an update of a column that is not published | 3 messages, each with only `id` and `ledger_step` |
| Debezium killed, a row saved, Debezium started | the row arrived once |
| Kafka stopped for 25 seconds, a row saved | the row arrived, without a restart |
| Kafka stopped for longer than the producer's limit, shortened to 6 seconds | Debezium exited with 1. After a restart the row arrived |
