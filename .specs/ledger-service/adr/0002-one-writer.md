# ADR 0002: One instance of the ledger writes, and any number read

- **Status:** Proposed
- **Date:** 2026-12-24
- **Deciders:** the owner of the repository
- **Scope:** `ledger-service`, and the new `ledger-reader`

## Context

- With row locks, payments that share a customer wait for each other. A busy merchant is in many payments at once.
- Each payment is a transaction of its own, so each waits for its own write to the disk.
- Reading balances and entries needs many instances. Saving payments needs an order.

## Decision

- **Two apps.** `ledger-service` writes: `Record` and `Confirm`. `ledger-reader` reads: `FindBalances` and `FindEntries`. Its
  database user can only read.
- **One writer, one spare.** Requests wait in a queue in memory. One thread takes all that wait, up to 500, and saves them
  in one transaction. It answers after the commit. Payments take turns there, so none locks a row to keep others away.
- **An advisory lock of PostgreSQL** says which instance is the writer. The lock belongs to the one connection that saves, so an
  instance that loses the connection loses both. The other instance is a spare, and refuses payments.
- **The writer caches balances.** They change after a commit only. They are thrown away when a save fails and when the
  lock is lost. A size limit drops the ones that were used longest ago.
- **Each save checks the balances it relied on.** The checks cannot see two requests of one transfer that change no balance in common, or whose change was undone by other money, and there the lock of the writer is what protects, see [19](../plan.md#19-one-writer). See
  [the checks](../plan.md#18-save-a-batch-of-requests-at-once).
- **The compiler asks for the lock.** Saving needs the `WriterLock`. Caching a balance and answering a caller happen
  after the transaction has returned, and it returns only once it is committed.

## Measured

On one machine, with 800 callers and PostgreSQL limited to 4 processors. The numbers compare the designs. They do not
promise a speed in production.

| Payments a second | Many customers | One busy merchant |
|---|---|---|
| Row locks | 1,867 | 279 |
| One writer, no memory, one statement for each change | 4,125 | 4,786 |
| One writer, with memory and one statement for each table | 5,370 | 5,384 |

All of these are payments between customers in one currency. A payment in two currencies writes five entries and not three. An earlier version, with no memory
and one statement for each change, saved with 200 callers:

| Payments a second in two currencies | Many customers | One busy merchant |
|---|---|---|
| Row locks | 1,518 | 304 |
| One writer | 2,959 | 3,508 |

Not measured: payments to a bank, and reads at the same time. [23a](../plan.md#23a-test-load-and-a-failing-writer) adds both.

| Two writers without the lock, stopped and started again | Result |
|---|---|
| 11,099 pairs of requests of which both must not win, one to each writer, with 4 kills | no wrong answer, no wrong balance |
| The same without the checks, shorter and with no kill | 34 wrong balances, 3 payouts left open |

| Failure of the writer, with the lock | Longest wait of a caller |
|---|---|
| The app is killed | 0.3 s |
| The connection is cut | 0.3 s |
| The database is off for 10 s | 11.4 s |

The callers of this test sent a request again after 0.05 s. A real transfer waits about 30 seconds for its second try, see
[when the writer changes](../decisions.md#when-the-writer-changes).

| The database is lost while its standby is behind | Confirmed payments that were gone |
|---|---|
| A commit does not wait for the standby | at least 5,600 |
| A commit waits for the standby | 0 |

## Industry practice

| Pattern | Source | Here |
|---|---|---|
| One thread changes the balances | [TigerBeetle](https://docs.tigerbeetle.com/concepts/performance/): "uses a single core by design" | Followed |
| Many payments in one save | The same page: up to 8,190 transfers in one request | Followed, with at most 500 |
| A session lock that ends with the connection | [PostgreSQL](https://www.postgresql.org/docs/17/explicit-locking.html) | Followed |
| Runtime state is in the database, not in memory | Common for services with several copies | Departs. The queue holds only requests that nobody was told are saved, and the balances are copies. Both can be lost at any moment |

## Consequences

- A payment that is sent while the writer changes stays `PENDING` for about 30 seconds. Then the consumer repeats it.
- More instances do not make saving faster. One writer is far above the planned peak of 200 calls a second.
- A balance that is changed by hand is noticed, and never overwritten.
- The writer connects to PostgreSQL directly. PgBouncer in transaction mode never supports this lock.
- There is one more app to run.

## Alternatives considered

- **Row locks:** correct, and several instances can write. Slow for a busy customer.
- **One app with both jobs:** fewer parts. But reads would take processor time from the one thread that saves.
- **A lease in Redis:** it can end while a save is still running. The lock ends with the connection that saves.
- **Only one instance, by Kubernetes:** no spare, and a forced delete can still leave two running.
- **A StatefulSet:** a fixed name for each instance, which nothing here needs.
- **Balances in Redis:** a second place that can differ from the database.
