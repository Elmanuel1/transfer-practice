# Dependencies: the ledger as its own service

All pages were read between 2026-12-23 and 2026-12-26. `VERIFIED` has a published page or a test that was run. `ACCEPTED RISK` is accepted when this plan is, and names the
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
| 1h | A limit on its slot, and room above it, protect the disk of the database | The slot keeps all log, see 1f. [PostgreSQL](https://www.postgresql.org/docs/17/runtime-config-replication.html): `max_slot_wal_keep_size` has no limit by default, and applies at a checkpoint. So the slot can keep more until the next one. 8b sets a limit, leaves room on the disk for more than that, and watches [`safe_wal_size`](https://www.postgresql.org/docs/17/view-pg-replication-slots.html) | VERIFIED in the docs |
| 1i | On a quiet database next to a busy one the slot still moves on | Connector page: it needs `heartbeat.interval.ms`, and also "regularly emit change events" from the captured database, for which it shows `heartbeat.action.query` with a table. Whether `pg_logical_emit_message` is enough is not documented | TO BE TESTED in 8b. Without it, the limit and the room of 1h protect the disk |
| 1j | One process is enough | Connector page: it "always uses a single task". The estimate below needs 400 small messages a second | ACCEPTED RISK. Signal: `MilliSecondsBehindSource` |
| 1k | A lost slot loses changes | Connector page: "silent data loss". `offset.mismatch.strategy=trust_slot` goes on from the new slot. The rows still wait, so the job of manual confirm finds them after 5 minutes | ACCEPTED RISK. Signal: age of the oldest request |
| 1m | A standby that takes over has the slot | Connector page: `slot.failover` is off by default, needs PostgreSQL 17, and `synchronized_standby_slots`. [PostgreSQL](https://www.postgresql.org/docs/17/logicaldecoding-explanation.html): the standby also needs a physical slot, `primary_slot_name`, `hot_standby_feedback`, `sync_replication_slots` and a database name in `primary_conninfo` | VERIFIED in the docs. Tested in 8b |
| 1n | The position of Debezium Server is in a file | Server page: `FileOffsetBackingStore` by default, and the folder must exist. It lists no store in Kafka | VERIFIED |
| 1o | A message can have only the columns of the row | [Event flattening](https://debezium.io/documentation/reference/stable/transformations/event-flattening.html): `ExtractNewRecordState` | VERIFIED |
| 1l | Its health can be checked | Server page: `/q/health` | VERIFIED |

## Kafka 4.4 and Spring Kafka 4.2.1

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 2a | An accepted message survives the loss of one broker | [Broker settings](https://kafka.apache.org/44/configuration/broker-configs/): needs 3 copies, `acks=all` and `min.insync.replicas=2`. The default minimum is 1 | VERIFIED |
| 2b | A retry waits without blocking other transfers | [Retry topics](https://docs.spring.io/spring-kafka/reference/retrytopic/how-the-pattern-works.html): one topic per delay. A retry is never early, and can be late | VERIFIED |
| 2c | Losing the order is safe | The same page: the order is lost. The consumer reads the row before each try (L8) | VERIFIED |
| 2d | The delays can be 30 s and 3 min | [Features](https://docs.spring.io/spring-kafka/reference/retrytopic/features.html): no list of delays, but "you can also provide a custom `BackOff` implementation" | VERIFIED |
| 2e | A failure after the last try is not lost | The row still waits, so manual confirm finds it. [DLT strategies](https://docs.spring.io/spring-kafka/reference/retrytopic/dlt-strategies.html): a topic for failed messages is made by default, and can be left out | VERIFIED |
| 2f | A message is done only after it was handled | [Containers](https://docs.spring.io/spring-kafka/reference/kafka/receiving-messages/message-listener-container.html): `RECORD` commits "when the listener returns". The default is `BATCH` | VERIFIED |
| 2g | Retry topics get enough copies | Features: "autocreated with one partition and a replication factor of -1", which is the default of the broker, and that can be 1. The plan sets 3 copies, `min.insync.replicas=2` and the partitions for the main topic and each retry topic | VERIFIED |

## gRPC 1.84.1 and Spring gRPC 1.1.2, as managed by Spring Boot 4.2.1

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 3a | We set the deadline ourselves | [Deadlines](https://grpc.io/docs/guides/deadlines/): "By default, gRPC does not set a deadline". No setting for a default is documented by [Spring Boot](https://docs.spring.io/spring-boot/reference/io/grpc.html) | VERIFIED |
| 3b | After a deadline the work can still be done | [Status codes](https://grpc.io/docs/guides/status-codes/), and [cancellation](https://grpc.io/docs/guides/cancellation/): no "mechanism to interrupt the application-provided server handler" | VERIFIED |
| 3c | Retries can be turned off | [Retry](https://grpc.io/docs/guides/retry/): on by default, without a policy, and can be disabled per channel | VERIFIED |
| 3d | A long ledger list must be split | [grpc-java](https://grpc.github.io/grpc-java/javadoc/io/grpc/ManagedChannelBuilder.html): a message is at most 4 MiB by default. A page has at most 500 entries | VERIFIED |
| 3e | One channel is reused | [Performance](https://grpc.io/docs/guides/performance/): "Always re-use stubs and channels when possible" | VERIFIED |
| 3f | A stopping server can cut off a call | Not documented on the Spring Boot and Spring gRPC pages. To the caller it is a missing answer, which L3 and L9 handle | VERIFIED |
| 3g | Fields can be added later | [Protobuf](https://protobuf.dev/best-practices/dos-donts/): never reuse a field number, and start each enum with an unspecified value | VERIFIED |
| 3h | 200 ms is long enough to start with | [AWS](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/): choose "an acceptable rate of false timeouts (such as 0.1%)", and use that percentile of the measured time. No real traffic is measured yet. A request waits for the batch before it and for its own. In a test 95% were answered within 190 ms with 800 callers at once, and within 65 ms with 200. Reads at the same time were not tested, see 23a. While the writer changes, a call gets no answer. A deadline that is too short is safe: the customer gets `PENDING`, and the request is repeated | ACCEPTED RISK. Signal: share of requests without an answer above 0.1%. The setting then follows the measured p99.9 |
| 3i | A circuit breaker stops calls to a server that is down, and tests it with a few | [Resilience4j](https://resilience4j.readme.io/docs/circuitbreaker) 2.4.0: opens at a failure rate, then permits a set number of calls. When it is open, a call fails with `CallNotPermittedException`. It is safe with many threads | VERIFIED |
| 3j | The breaker opens only after enough calls | Same page: below `minimumNumberOfCalls` it stays closed "even if all" fail. With little traffic each call waits its 200 ms, as without a breaker | VERIFIED |
| 3k | Generated code works with the library that Spring Boot manages | [Protobuf](https://protobuf.dev/support/cross-version-runtime-guarantee/): code from a newer compiler never works with an older library. The compilers have the same versions as the libraries, 4.36.2 and 1.84.1 | VERIFIED |
| 3l | The server learns that a caller stopped waiting | [Cancellation](https://grpc.io/docs/guides/cancellation/): the library does not stop the work, so the server must check | VERIFIED |
| 3m | A client can send calls only to the writer | [Health checking](https://grpc.io/docs/guides/health-checking/): a client stops sending to a server that says it is not healthy. `pick_first` does not do this, `round_robin` does | VERIFIED in the docs, to be tested in 12a |
| 3n | A client notices a server that is gone without closing the connection | [Keepalive](https://grpc.io/docs/guides/keepalive/): off by default for a client. A server allows a ping every 5 minutes by default, and [closes the connection](https://grpc.github.io/grpc-java/javadoc/io/grpc/ServerBuilder.html) of a client that sends more. A client may [raise a short time](https://grpc.github.io/grpc-java/javadoc/io/grpc/ManagedChannelBuilder.html), and the [design](https://github.com/grpc/proposal/blob/master/A8-client-side-keepalive.md) names 10 seconds as the least | VERIFIED in the docs, to be tested in 12a |
| 3o | The balancing by health is in a library | [grpc-java](https://github.com/grpc/grpc-java/blob/master/services/src/main/java/io/grpc/protobuf/services/internal/HealthCheckingRoundRobinLoadBalancerProvider.java): in `grpc-services`, which the client starter of Spring Boot does not bring. 12a adds it | VERIFIED |

## Instant payments

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 6a | Instant payments have no cutoff | Canada: the [Real-Time Rail](https://www.payments.ca/canada-launches-real-time-rail-bringing-247-payment-infrastructure-national-economy) runs all day, every day. For Nigeria, the hours of the provider are to be checked with it | ACCEPTED RISK. Signal: refusals at certain hours |
| 6b | An answer normally comes within a minute | Canada: [10 seconds](https://www.payments.ca/sites/default/files/RTR_ParticipationGuide_PaymentServiceProviders.pdf) from end to end. Nigeria: the receiver is credited [within 60 seconds](https://www.cbn.gov.ng/out/2018/bpsd/regulation%20on%20instant%20payment.pdf), section 5.3 | VERIFIED |
| 6c | Asking for the status is normal | Canada: a receiver without an outcome "must send a Payment Status Request Message", [Rule 6](https://www.payments.ca/sites/default/files/rtr_rule6.pdf), section 17 | VERIFIED |
| 6d | 24 hours is the limit for a refund in Nigeria | The same regulation, section 11: a fine for each failed transfer not reversed in 24 hours, based on complaints. The text is of 2018. Summaries of the update of March 2026 name no new time | ACCEPTED RISK. Signal: a check with a licensed partner before launch |
| 6e | ISO 20022 has a request to cancel a payment, with three answers | [BNY guide](https://www.bny.com/assets/corporate/documents/pdf/iso-20022/learning-guide-module-7.pdf): `camt.056`, answered by `camt.029` with `CNCL`, `PDCR` or `RJCR` | VERIFIED |
| 6f | It has a request for the status, and codes for the answers | [Payments Canada](https://www.payments.ca/sites/default/files/RTR_FItoFI_PaymentStatusReport_pacs.002.pdf): `ACSC`, `RJCT`, and `PDNG` in response to a `pacs.028` | VERIFIED |
| 6g | A bank cancels a payment that it does not know | [EPC](https://europeanpaymentscouncil.eu/sites/default/files/kb/file/2018-11/EPC115-06%20SCT%20Interbank%20IG%202019%20V1.0.pdf): the reasons to refuse a recall include `NOOR`, the original payment was never received. So a bank can refuse. Each one is asked before it is connected | ACCEPTED RISK. Signal: payments that wait for a person for this reason |

## PostgreSQL 17

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 4a | No transaction or foreign key covers both databases | [Overview](https://www.postgresql.org/docs/current/manage-ag-overview.html): databases "are isolated from each other" | VERIFIED |
| 4b | A user who locks a row needs an update right | [SELECT](https://www.postgresql.org/docs/current/sql-select.html): `FOR UPDATE` needs `UPDATE` on at least one column | VERIFIED |
| 4c | The migrations create the publication | [CREATE PUBLICATION](https://www.postgresql.org/docs/17/sql-createpublication.html): the creator must own the table, and needs `CREATE` on the database | VERIFIED |
| 4d | The published columns include the primary key | [Column lists](https://www.postgresql.org/docs/current/logical-replication-col-lists.html): "must include the table's replica identity columns" | VERIFIED |
| 4e | Two saves cannot block each other forever | [Locking](https://www.postgresql.org/docs/current/explicit-locking.html): PostgreSQL ends one of two transactions that wait for each other. This can happen while two batches are saved at once: in 18, and from 19 on only with two writers. The batch that was ended is saved again | VERIFIED, seen in a test |
| 4f | A transfer lock also locks its quote | `findByIdForUpdate` joins both tables, and 4b holds for each. Every app that locks a transfer gets the one-column right on `quotes` | VERIFIED |
| 4g | The lock of the writer ends with its connection, and not with a transaction | [Locking](https://www.postgresql.org/docs/17/explicit-locking.html): "held until explicitly released or the session ends" | VERIFIED |
| 4h | The lock does not work through a pooler that shares connections | [PgBouncer](https://www.pgbouncer.org/features.html): session-level advisory locks are "Never" supported in transaction pooling. Tested: a connection that has the lock gets it again when it asks again, and another one does not | VERIFIED. The writer connects directly, and each save asks for the lock again |
| 4i | A client can set the TCP keepalive of its own connection | [Connections](https://www.postgresql.org/docs/17/runtime-config-connection.html) has the settings. Tested: a client can set all of them, and a writer without a network lost the lock after 6 seconds. With the defaults it still had it after 25 | VERIFIED |
| 4j | With one database server, a commit waits only for the disk of that server | [Log settings](https://www.postgresql.org/docs/17/runtime-config-wal.html): without `synchronous_standby_names`, it waits for the local disk | ACCEPTED RISK until there is a second server: when the disk is lost, so are the payments since the last daily backup |
| 4k | With a second server, waiting for it can stop all payments | [Standby servers](https://www.postgresql.org/docs/17/warm-standby.html): commits "may never be completed" if a synchronous standby crashes. Tested: without the wait, at least 5,600 confirmed payments were gone after the switch to a standby that was behind. With it, none | VERIFIED. The [rule](decisions.md#the-database-of-the-ledger) is to wait. With only one standby, payments stop while it is down |
| 4m | The writer finds the server that takes writes | [Driver](https://jdbc.postgresql.org/documentation/use/): an address can list several servers, and `targetServerType=primary` picks the one that takes writes | VERIFIED in the docs, to be tested in 23b |
| 4n | One backup has both databases at the same moment | [pg_basebackup](https://www.postgresql.org/docs/17/app-pgbasebackup.html): it always copies the whole server, not one database | VERIFIED |
| 4r | Only a superuser can take the right to advisory locks away | [Privileges](https://www.postgresql.org/docs/17/ddl-priv.html): `PUBLIC` may execute every function by default. The functions belong to the superuser, and `REVOKE` by another user only warns | VERIFIED |
| 4s | A user can have a limit of connections | [CREATE ROLE](https://www.postgresql.org/docs/17/sql-createrole.html): "only enforced approximately", and never for a superuser | VERIFIED |
| 4l | A real PostgreSQL 17 starts in the tests | [Testcontainers](https://java.testcontainers.org/modules/databases/postgres/) starts the official image in Docker, and removes it when the tests end. Spring Boot manages its version, 2.0.5 | VERIFIED on a Mac with an Apple processor and in CI on Linux |
| 4o | Reading what is not on the standby yet does not wait | Tested on PostgreSQL 17 with a standby that is away: a commit that was waiting counts as saved after a restart, and a read of it answers at once. A read with `pg_logical_emit_message(true, ...)` waits for the standby. With one server it waits only for the disk. Also tested: 6 seconds after its client was killed, a commit was still waiting, hidden, and with its lock. After `pg_cancel_backend` it was visible and the lock was free, and the driver had the warning `01000` on the connection. With `synchronous_commit` set to `off` or `local`, a commit did not wait and gave no warning | VERIFIED. The [rule](decisions.md#the-database-of-the-ledger) is that a repeat waits too |
| 4p | Many readers can use all connections | [Connections](https://www.postgresql.org/docs/17/runtime-config-connection.html): 100 by default, for all users together. Tested: with `CONNECTION LIMIT` on the user of the reader, its next connection is refused, and the writer still gets one. The limit holds back only the user that has it, so each user gets one | VERIFIED. The limit comes in 16 |
| 4q | Which warnings a commit can give | The [documentation](https://www.postgresql.org/docs/17/sql-commit.html) names one: no transaction is open, `25P01`. The [source](https://github.com/postgres/postgres/blob/REL_17_STABLE/src/backend/replication/syncrep.c) has two for the standby: a cancelled wait, which has the general code `01000`, and a connection that an administrator ends, `57P01`. The rest are `01000` too: a queue of `NOTIFY` that fills up, a file that cannot be removed, locks or memory that a fault in PostgreSQL left behind, and what a trigger of our own gives. Tested on PostgreSQL 17: a full queue of `NOTIFY` gives `01000`. A file that could not be removed gave no warning to the client. Tested through the writer: of the two for the standby and the one without a transaction, only the cancelled wait arrives as a warning. A connection that an administrator ends is an error, `08003`, and without an open transaction the driver sends no commit. An empty `synchronous_standby_names` gives no warning. The [documentation](https://www.postgresql.org/docs/17/errcodes-appendix.html) says to test the code and not the text | VERIFIED. `01000` alone does not prove that it was the standby, so every warning means that the commit is not confirmed |

Debezium needs a server with `wal_level=logical`, so its tests have a PostgreSQL of their own.

## Logs and metrics

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 7a | Four signals show the health of a service: time, traffic, errors and how full it is | [Google SRE](https://sre.google/sre-book/monitoring-distributed-systems/). It also keeps the time of failed calls apart, uses histograms and not averages, and wakes a person only for something to act on | VERIFIED |
| 7b | Names and units | [OpenTelemetry](https://opentelemetry.io/docs/specs/semconv/general/naming/): lower case with dots, plural for counters, `.duration` for times, no unit in the name | VERIFIED |
| 7c | Spring times each gRPC call | [Spring Boot](https://docs.spring.io/spring-boot/reference/io/grpc.html): on by default when Micrometer is there. The names `grpc.server` and `grpc.client` are in Micrometer 1.18.1. OpenTelemetry calls them `rpc.server.call.duration` and `rpc.client.call.duration` | VERIFIED in the docs and the library, to be tested in 24a |
| 7d | Times can be sent in seconds, with chosen limits | [Spring Boot](https://docs.spring.io/spring-boot/reference/actuator/metrics.html) has `management.metrics.distribution.slo`. Its settings also have `management.otlp.metrics.export.base-time-unit`, with milliseconds as the default | VERIFIED, to be tested in 24a |
| 7e | Logs can be JSON without a library | [Spring Boot](https://docs.spring.io/spring-boot/reference/features/logging.html): `logging.structured.format.console` with `ecs`, `gelf` or `logstash` | VERIFIED |
| 7f | What must stay out of logs | [OWASP](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html): personal data, bank account data, passwords and tokens. It prefers formats such as JSON, against forged lines | VERIFIED |
| 7g | The error of a failed check holds the whole row | The [driver](https://jdbc.postgresql.org/documentation/use/) adds the detail of the server by default. Tested with PostgreSQL 17 and driver 42.7.15, which the build uses: a failed `CHECK` or `NOT NULL` has the row, with long values cut at 64 characters. A duplicate has only its key. With `logServerErrorDetail=false` neither is there | TESTED |

## Flyway 13.12.2

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 5a | It runs without an app, with a user of its own | The [official image](https://hub.docker.com/r/flyway/flyway) takes `FLYWAY_URL`, `FLYWAY_USER` and `FLYWAY_PASSWORD`. CI runs it twice on an empty PostgreSQL 17 for each database | TESTED |

## Size

No traffic numbers exist. The estimate assumes 100 new transfers a second at the peak, all sent by a bank.

| What | Per transfer | At 100 a second |
|---|---|---|
| Ledger calls that change money | 2: `SEND`, `DELIVER` | 200 calls a second |
| Row changes, so Kafka messages. The consumer skips the 2 without a request | 4: created, answered, bank event, answered | 400 messages, about 0.4 MB a second |
| Ledger rows | 2 transactions, 6 entries, about 2 KB | about 17 GB a day if the peak lasted all day |

- **First limit:** the disk of the ledger database. Rows are never deleted, so splitting the table by month comes first.
- **One busy customer:** all payments go through one writer, so a busy balance is not slower than others. It saved about 5,300 a second in one
  currency in a [test](adr/0002-one-writer.md#measured), and about 3,000 in two with an earlier version.
- **An outage of one hour:** each of the 100 new transfers a second gets 3 tries, one of them in its request, so 300 calls a second. That
  does not grow with the length of the outage. The job makes one failing call in each run. Afterwards about 360,000
  transfers are in manual confirm, which is 3,600 calls of 100. At an estimated 10 ms for each transfer, to ask and to
  save, that takes about an hour. Several calls at once are the next improvement if that is too slow.
  A first request older than 15 minutes that the ledger does not have is closed in the same call.

## Probe

Run on 2026-12-23 with PostgreSQL 17, Kafka 3.9.1 and Debezium Server 3.3.1. The plan uses Debezium 3.8 and Kafka 4.4, so
pull request 8b repeats each case as a test on those versions.

| Case | Result |
|---|---|
| Insert, then an update that sets the same value, then an update of a column that is not published | 3 messages, each with only `id` and `waiting_for` |
| Debezium killed, a row saved, Debezium started | the row arrived once |
| Kafka stopped for 25 seconds, a row saved | the row arrived, without a restart |
| Kafka stopped for longer than the producer's limit, shortened to 6 seconds | Debezium exited with 1. After a restart the row arrived |
