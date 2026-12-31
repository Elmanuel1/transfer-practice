# Alerts

What to watch, when to call somebody, and how to repair it. The apps send metrics over OpenTelemetry and know no alerting tool, so whoever runs them sets these up
in the tool they have. The limits are first guesses. Set them again after some weeks of real traffic.

- **Call now:** customers or money are affected, or soon will be. Somebody acts at once, also at night.
- **Next working day:** nothing is lost if it waits until then.

What each metric means is in [NOTES.md](NOTES.md). "Missing" is no sample at all from any instance of the app. "No number" is what the scheduler sends when it cannot
read the database (`NaN`). It is never above a limit, so an alert has to ask for it by itself. Turn on an alert about a missing metric once every instance runs a version that sends it.

## Call now

| # | Alert | When | Then |
|---|---|---|---|
| 1 | An app is silent | no metric of the app for 3 minutes, for `ledger-service` and `ledger-reader` 1 minute. `fictional-bank-proxy` counts for each `bank` | [An app](#an-app) |
| 2 | Nobody writes in the ledger | the sum of `ledger.writer.active` is 0 or missing for 1 minute | [The writer](#the-writer) |
| 3 | The ledger does not answer | from `transfer-service`, for `Record`: `no_answer` and `breaker_open` of `ledger.calls` are over 5% in 5 minutes, and at least 10 | [The writer](#the-writer) |
| 4 | Customers get errors | `http.server.requests` with a status from 500 on are over 5% in 5 minutes, and at least 10 | [An app](#an-app) |
| 5 | Money waits | the highest `transfer.requests.overdue` is above 0. Or the highest `transfer.requests.oldest.age` of a request to the ledger is over 12 minutes: every `request` but `SEND_TO_BANK` and `RESULT`. Or one of them is missing or no number for 5 minutes | [Money that waits](#money-that-waits) |
| 6 | Something else changed a balance | `ledger.batch.failures` with `balance_changed` grew | [A changed balance](#a-changed-balance) |
| 7 | PostgreSQL | it does not answer for 1 minute, a commit waits for the standby for 30 seconds, or a disk is over 80% full | [PostgreSQL](#postgresql) |
| 8 | Debezium does not read | for the one of `transfers`, and for the one of each bank: its slot is not there, `lost` or not `active` for 2 minutes. Or `confirmed_flush_lsn` is behind where `pg_current_wal_lsn()` was 5 minutes ago. Or `safe_wal_size` is under half of the limit. Or the table is not in the publication | [Debezium](#debezium) |
| 9 | `transfer-consumer` does not read | the sum of `kafka.consumer.coordinator.assigned.partitions` is under 54, or missing, for 5 minutes. 54 is 9 topics with 6 partitions each: the one of the transfers and one for each bank, and for each of these 2 more for the retries. Or Kafka does not answer for 2 minutes | [Kafka](#kafka) |
| 10 | The rates are old | the lowest `exchange.rates.age` of all instances is over 5 minutes, or missing for 5 minutes | [The rates](#the-rates) |
| 11 | A scheduled payment is late | the highest `transfers.oldest.age` with `due` is over 1 hour, or it is missing or no number for 5 minutes | [Scheduled payments](#scheduled-payments) |
| 12 | A bank does not answer | for each `bank`: the highest `bank.breaker.open` is 1 for 5 minutes, and the highest `bank.payments.oldest.age` is over 5 minutes. Or that age is over 30 minutes, or missing or no number for 5 minutes. Or the highest `bank.messages.oldest.age` is over 5 minutes. Or `bank.payments.overdue` or `bank.answers.rejected` grew | [A bank](#a-bank) |
| 13 | The alerts themselves | a test alert that is always on stops arriving. Something outside of the monitoring has to look at it | Repair the monitoring. Until then nobody hears of anything |

## Next working day

| Alert | When |
|---|---|
| Two writers | the sum of `ledger.writer.active` is over 1 for 5 minutes |
| An error in a log | `logback.events` with the level `error` grew in 10 minutes, and none of the alerts above is on. An `ERROR` always means that a person has to look |
| Redis is down | `job.turns` with `redis-down` grew by 3 in 5 minutes, or `job.lease.renewal.failures` or `exchange.rates.invalidation.failures` grew |
| A job fails | over all instances `job.failures` grew by 3 in 5 minutes, or in 20 for `manual-confirm`, which runs every 5 |
| A request breaks the ledger | `ledger.batch.failures` with `java_error` grew, or `ledger.save.duration` with `refused_by_check` counted one |
| Few connections are left | a user has over 80% of its `CONNECTION LIMIT` for 30 minutes. During an update, a third instance uses all of them for a short time |
| The standby could not take over | it is not connected, or its slot is not synced, for 5 minutes |

## One cause, one call

One fault can set off several alerts. While the one on the left is on, the ones on the right stay quiet. It never silences one about another database server or another bank:

| This one is on | These stay quiet |
|---|---|
| 7, because the PostgreSQL of the apps does not answer | 2 to 5, 8 for `transfers`, 10 and 11 |
| 7, because the PostgreSQL of a bank does not answer | 8 and 12 for this bank |
| 7, because a commit in the PostgreSQL of the apps waits for the standby | 2 to 5 |
| 2, nobody writes | 3 |
| 9, because Kafka does not answer | 8, and the partitions in 9 |
| 8 for `transfers`, or 9 | 5 |
| 1, for `scheduler` | what is missing in 5 and 11 |
| 1, for the proxy of a bank | what is missing in 12 for this bank |

Alert 5 does not say which bank its payments wait for. So nothing about one bank silences it.

`ledger.breaker.open` is no alert. A breaker closes only when somebody calls, so at night it can stay open long after the ledger is back.
For the same reason, `bank.breaker.open` counts only while a payment waits.

## What PostgreSQL has to be asked

No app can say this, so the monitoring of the database asks. The first query also gives rows when all is well. For the others, the tables above say how long a row has to stay. The user of the monitoring needs the role `pg_read_all_stats`: without it, PostgreSQL hides what other users wait for, and the first query gives no row. The [fault test](README.md#the-fault-test) breaks one thing at a time, and checks that alerts 1 to 5, 9, 12, "Redis is down", "An error in a log" and the slot of 8 go off, and that none of the metrics sets one off when nothing is broken. It does not check the others.

Alert 7, in the database server of each app: commits that wait for the standby. A short wait is normal, and PostgreSQL does not say when one began.
So the alert goes off when a row with the same `pid` and `query_start` comes back for 30 seconds.

```sql
SELECT pid, query_start FROM pg_stat_activity WHERE wait_event_type = 'IPC' AND wait_event = 'SyncRep';
```

Alert 8, in the database `transfers` and in the one of each bank: [debezium/alert.sql](debezium/alert.sql).

`confirmed_flush_lsn` and `safe_wal_size` are in `pg_replication_slots` too. The first follows `pg_current_wal_lsn()` every 10 seconds, also without payments. On a server that writes nothing, both stand still.

The connections of each user, next to its limit:

```sql
SELECT rolname, count(pid) AS used, rolconnlimit FROM pg_roles LEFT JOIN pg_stat_activity ON usename = rolname
WHERE rolconnlimit > 0 GROUP BY rolname, rolconnlimit HAVING count(pid) > 0.8 * rolconnlimit;
```

## Repairs

No repair can pay twice: every request has an id, and the ledger does each one once. So starting an app again is always safe.

### An app

1. Read the end of its log. An app that cannot start says why there.
2. Start it again. Each app can run beside another instance of itself.
3. When it stops again, look at what it needs: PostgreSQL for all, Kafka for `transfer-consumer`, the ledger for `transfer-service`, the settings of its bank for a proxy. Then go back to the version before.

### The writer

1. When PostgreSQL is down, start there.
2. The log of each `ledger-service` says whether it is the writer, and why not. "another connection has the writer lock" means that a connection of somebody else holds it:

   ```sql
   SELECT a.pid, a.usename, a.client_addr, a.state FROM pg_locks l JOIN pg_stat_activity a USING (pid) WHERE l.locktype = 'advisory' AND l.granted;
   ```

3. Start the instance again that hangs. The payments wait, and move by themselves once there is a writer.

### Money that waits

1. When alert 1, 2, 7, 8 or 9 is on, repair that first. What waited then moves within 10 minutes, without help.
2. Find the transfers that are left, in the database `transfers`:

   ```sql
   SELECT id, status, waiting_for, waiting_since FROM transfers WHERE waiting_for IS NOT NULL ORDER BY waiting_since LIMIT 20;
   ```

3. Search the logs for each id, as `transfer_id`. An `ERROR` says what the ledger or the bank has against it. Never change the row by hand: the ledger may have moved the money already, or the bank may have paid.
4. With `SEND_TO_BANK` or `RESULT` they wait for [a bank](#a-bank).

### A changed balance

Only `ledger-service` may change a balance. The payments go on, but the books may be wrong.

1. Find who wrote: a person, a script, or a second program with the user of the ledger. Stop it.
2. Compare each balance with its entries. This gives the ones that differ:

   ```sql
   SELECT b.account_id, b.currency, b.balance, b.starting_balance + coalesce(sum(e.amount), 0) AS by_entries
   FROM balances b LEFT JOIN ledger_entries e USING (account_id, currency)
   GROUP BY b.account_id, b.currency, b.balance, b.starting_balance
   HAVING b.balance <> b.starting_balance + coalesce(sum(e.amount), 0);
   ```

### PostgreSQL

1. When it is down, start it, or let the standby take over. [What to do after a takeover](README.md#a-standby-that-takes-over).
2. When commits wait for the standby, start the standby. No payment is lost, but none is answered either.
3. When the disk is full, look whether the slot keeps the log: [the disk of the database](README.md#the-disk-of-the-database).

### Debezium

1. When it has ended, start it. It goes on where it was.
2. When the slot is `lost` or not there: [when the slot is lost](README.md#when-the-slot-is-lost).
3. When it runs and sends nothing, run [debezium/alert.sql](debezium/alert.sql). When it answers "the publication": [when the publication changes](README.md#when-the-publication-changes).
4. Otherwise read the log of PostgreSQL:
   - The publication does not exist: [when the publication changes](README.md#when-the-publication-changes). This also happens when somebody made it again.
   - It names a slot of `synchronized_standby_slots`: the standby is down, or this server does not have that slot. See [a standby that takes over](README.md#a-standby-that-takes-over).

### Kafka

1. When Kafka is down, start it. Then see whether Debezium still runs: it ends after 1 to 2 minutes without Kafka.
2. When it came back without its topics: [when Kafka is lost](README.md#when-kafka-is-lost).
3. When the log of `transfer-consumer` has `TopicAuthorizationException`, give its user [its rights](README.md#the-databases) again. It reads again within 10 seconds.

### The rates

At 10 minutes, quotes between two currencies stop. Transfers in one currency go on.

1. Read the log of `exchange-rates`: whether the provider does not answer, or sends rates that cannot be used.
2. When all is well there, look whether an instance runs, and whether it can write to PostgreSQL.

### Scheduled payments

1. Look whether `scheduler` runs.
2. Search its log for "was not sent". Without a rate for the day, the payment waits for one: see [the rates](#the-rates).

### A bank

The money of the customer comes back only when the bank or its proxy says that nothing was paid. So nobody loses money while the bank is away, and nobody is paid twice.

1. When `bank.breaker.open` is 1, the proxy cannot reach the bank, or gets no answer that it understands. Look whether the bank has an outage. Then look at the address, the key and the network of the proxy.
   A payment that waited 10 minutes is not sent any more. The proxy asks the bank about it once the bank is back, and cancels it when the bank does not have it.
2. Find the payments that are left, in the database of the bank:

   ```sql
   SELECT id, status, sends, first_sent_at, last_sent_at, next_call, next_call_at FROM payments WHERE next_call IS NOT NULL ORDER BY created_at LIMIT 20;
   ```

3. Search the log of the proxy for each id, as `transfer_id`. Then ask the bank what became of it. Never send it again by hand, and never change the row.
4. When `bank.answers.rejected` grew, the `ERROR` in the log says what the bank said and what we have. The payment keeps the result that is saved. Ask the bank which of the two is right.
5. When `bank.messages.oldest.age` is high, the proxy saved a message and cannot process it. The bank does not send it again. Search the log for `Could not process the messages of the bank`: its error names the `message_id` of the row in `bank_messages`. All later messages of that bank wait behind it, also those about returned money. Fix the cause, and the proxy goes on by itself.
   Until then it tries again every second. A message that a newer version of the proxy saved waits until that version runs again.

## What no alert sees

- **A payment that a bank holds for less than 30 minutes.** The proxy asks the bank by itself.
- **A rate that the provider stopped changing.** The age is as old as the provider says that its rates are.
- **A currency pair that the provider leaves out.** Quotes for it stop, and all others go on.
