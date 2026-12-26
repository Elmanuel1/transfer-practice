# Plan: the ledger as its own service

Twenty-four pull requests, each stacked on the one before. 17 to 24 come between 3 and 4, and the others keep their numbers. Each keeps the build green and can be deployed on its own, except 13, see below. The
code they start from is `main` at `07601b4`.

## Order

1. **1 to 3, 17 to 21, 24, 22, 23, then 4** build the ledger: one app that writes and one that reads. Nothing calls them.
2. **5 to 8** build the waiting step, the consumer and Debezium. No row waits yet.
3. **9 to 11** move one operation at a time to "save first, then record", still on the ledger tables in the same
   database. Here the behaviour changes.
4. **12 to 14** switch to the ledger service, and add the job for manual confirm.
5. **15 and 16** remove the old tables, and limit what each user of the databases can do.

In 9 to 11 a step is recorded and answered in one local transaction, as today. So no answer can get lost, and manual
confirm is not needed before 13. The job comes after the switch, because before it the ledger service does not have the
payments, and would close them. Between 13 and 14 a step whose 3 tries got no answer keeps waiting, the
metric shows it, and nothing settles it. So real customers use 13 only together with 14. Each pull request that changes the API also changes `TASK.md` and the other documents.

## Pull requests

Points are an estimate, with 4 as the most for one pull request.

| # | What it does | Points | Requirements |
|---|---|---|---|
| 1 | Move the shared types to the modules `ledger-model` and `database` | 2 | none, no behaviour change |
| 2 | Add the contract of the ledger service | 2 | none, not used yet |
| 3 | Add the ledger service, which records a request | 4 | L12, L13, L14, L32 |
| 17 | Test the ledger on a real PostgreSQL | 2 | none, only tests |
| 18 | Save a group of requests at once, with checks in place of row locks | 4 | L33, L34, L35 |
| 19 | Let one instance write, with a lock and a queue | 4 | L35, L36, L37, L38, L41, L51 |
| 20 | Cache the balances in the writer, in one pull request with 19 | 2 | L39 |
| 25 | Record each movement as a debit and a credit, also for people outside | 4 | L53, L54, L55 |
| 21 | Handle a bad request and a slow caller | 2 | L40, L42, L45 |
| 24 | Add the logs and metrics of the ledger | 3 | L43, L48, L49 |
| 22 | Add the app that reads balances and entries | 3 | L44 |
| 23 | Test load and failures with one command | 3 | none, only tests |
| 4 | Let the ledger service say what it has for a request | 2 | L15, L16, L26, L46 |
| 5 | Add the columns for a waiting step | 2 | none, not used yet |
| 6 | Add the waiting transfer to the model | 3 | none, not used yet |
| 7 | Add the consumer that carries out waiting steps | 4 | L8, L9, L18, L50 |
| 8 | Send waiting steps to Kafka with Debezium | 4 | L19, L20 |
| 9 | Save a new transfer first, then move its money | 4 | L1, L2, L4, L11 |
| 10 | Carry out bank events through the consumer | 3 | L5, L24, L25 |
| 11 | Carry out scheduled transfers through the consumer | 3 | L6, L7 |
| 12 | Add the client of the ledger service, with a circuit breaker | 3 | L30, L47, not used yet |
| 13 | Use the ledger service for all money | 4 | L2, L3, L11, L17, L23 |
| 14 | Settle the transfers in manual confirm with a job | 3 | L10, L27, L28, L29, L30, L31 |
| 15 | Drop the old ledger tables | 1 | none |
| 16 | Limit the locks and connections of each database user | 2 | L21, L22, L44, L52 |

### 1. Shared types

- **Moves** from `core` to `ledger-model`: `Currency`, `LedgerTransaction`, `LedgerEntry`, `LedgerTransactionKind`,
  `AccountBalance`, `AccountBalanceId`, and their exceptions `TooManyDecimalsException`, `InsufficientFundsException` and
  `UnbalancedLedgerException`
- **Moves** from `core` to `database`: `Database` and `DbTransaction`
- **Package names** stay
- **Changes:** `settings.gradle`, `architecture/build.gradle`, `gradle/coverage.gradle`
- **Tests:** the existing ones

### 2. Contract

- **Adds:** module `ledger-api` with `ledger.proto`: `Record`, `Confirm`, `FindBalances`, `FindEntries` (streamed)
- **Rules:** an amount is a string with its currency, never a floating point number. Each enum starts with an unspecified
  value. A request that the ledger cannot read is an answer too, so the client does not take it for a missing one. The generated package ends in `.generated`, which the build rules already leave out
- **Dependencies:** gRPC, Protobuf, and the Protobuf Gradle plugin, in the version catalog, lock files and checksums
- **Tests:** amounts of each currency keep their value and decimals through the contract

### 3. Ledger service: record

- **Adds:** app `ledger-service` with its own database. `V1` creates `accounts`, `balances`, `ledger_transactions`,
  `ledger_entries`, `refused_payments`, and our own accounts
- **Bookkeeping:** `Bookkeeping` turns a request into ledger transactions, as [decisions.md](decisions.md#bookkeeping) says.
  `Bank` moves to `ledger-model`, because both sides name a bank
- **Package:** `com.example.ledger`, with its migrations in `flyway/ledger`. `core` has classes and migrations of the same
  names until 13 and 15
- **Build:** the architecture rules run once for each base package, each with its list of classes that must be found. The
  rule on open transactions names the shared `DbTransaction` in both runs. The null checks cover both packages
- **Start-up:** the app imports the shared `Database` by name, because it is outside its package
- **Classes:** `LedgerController`, `LedgerService`, `LedgerRepository`, `AccountBalanceService`,
  `AccountBalanceRepository`. Each has at most 5 dependencies and 200 lines
- **Checks:** what a request alone can show is checked at the edge, in the mappers. `Bookkeeping` checks, under the locks, that
  the request can follow what is recorded for the transfer
- **Statements**, in one transaction: lock the transfer; read what is recorded for it; read its refusal; lock the balances of its
  customers in order; then either update the balances and insert the transactions and entries, or insert the refusals
- **The lock of a transfer** is `pg_advisory_xact_lock` on a hash of its id, because a transfer that is new has no row to lock. It ends with
  the transaction. So the requests of one transfer take turns, whatever sender or currency they name. Two transfers with the same hash only
  wait for each other
- **Build rules:** gRPC joins the list of libraries that services must not use
- **Address:** the app listens on `127.0.0.1` until it has encryption and a login. A deployment sets another address
- **Order:** `pay` and `send` must be the first request of a payment. `deliver` and `return` need money in transit, and a `return` after `deliver` needs what the bank paid.
  Anything else is an error, so one payment cannot take its money twice
- **Accounts:** a customer needs a balance in the currency of the payment. Our own accounts cannot send or receive one
- **Refused stays refused:** after a refusal, a `pay` or `send` of the payment is refused too, whatever its amounts. An
  error for other amounts is for a recorded request
- **Names:** what a payment asks the ledger to do at one moment is a *request*. In the code it is a `LedgerRequest`, and in the
  contract a `RecordRequest`
- **Too little money** is a refusal only for `pay` and `send`. The other requests take no new money
- **Tests:** the same request twice; 20 at the same moment; two first requests at the same moment, with
  other currencies and with other senders; refused, then money arrives, then
  repeated; other amounts, bank and currency; unknown account; each request in the wrong order; a deliver and a return at the
  same moment; a failure between two statements leaves
  nothing behind; each account of our own in the code is in the table

### 17. Test the ledger on a real PostgreSQL

- **Why:** H2 has no advisory locks, and does not know the statements of 18
- **Adds:** Testcontainers, for tests only. It starts PostgreSQL 17 in Docker, on a developer's machine and in CI. All tests of
  the module share one container, which is removed when they end
- **Changes:** `LedgerSpecification`, the test settings, the version catalog, the lock file, and the checksums
- **Removes:** H2 from `ledger-service`, with its copy of the lock and the placeholder `stored`
- **Tests:** the existing ones, all on PostgreSQL

### 18. Save a group of requests at once

- **Changes:** `LedgerService.record(request)` becomes `recordAll(requests)`. Until 19 the controller passes a group of one
- **Classes:**

| Class | Where | Does |
|---|---|---|
| `Batch` | `models.ledger` | decides about the requests in order, in memory. A later request sees the ones before it. It has one answer for each request, and what has to be saved: changed balances, new transactions and new refusals. It uses `Bookkeeping` as it is |
| `LedgerRecords` | `models.ledger` | what the ledger has for the transfers of the group |
| `LedgerChangedException` | `exception` | a check found a difference |
| `WrongRequestException` | `exception` | what the exceptions for a wrong request have in common. `LedgerAnswer.Wrong` carries one |

- **Statements for a group, in one transaction:**
  1. Read the balances of the customers that the requests name, and after them the transactions and refusals of the transfers: one statement each
  2. Update the balances of the customers of all requests that it records, in one statement, each only if it is still what was read. A sender whose balance stays
     the same is in it too, so its row is locked
  3. Insert the transactions, the entries and the refusals: one statement each
  4. For each refusal, read the balance of the sender again and compare it. Without a lock on its row, because only the writer changes a balance
- **The checks:** a difference in 2 or 4 undoes the whole group. The caller of a group of one gets a failed call, and repeats it
- **Order matters:** the balances are read before the transactions. A payment that another writer records in between is then either among the
  transactions, or it has changed the balance and the check fails. In the other order, one writer could refuse what the other has recorded.
  A later request, such as a return, names no customer, so its balance is read after the transactions. When two of them are saved at once, a rule of the tables stops the second one
- **Answers leave after the commit.** `inTransaction` returns only once the batch is committed. It throws when it is not, and inside a transaction that is open already
- **Wrong requests:** one that cannot be recorded gets its error, and the rest of the group is saved. A balance that would not fit in the table is
  such an error
- **Two groups can block each other,** because PostgreSQL does not promise the order in which one `UPDATE` locks. PostgreSQL ends one of them, and its callers repeat. From 19 on only one
  group is saved at a time
- **Tests:** the existing ones, where a call that fails is sent again, as a real caller does; a group with a repeat, a refusal and an error; money that arrives and is spent in one group; a balance
  changed by hand; two writers at once for each of: pay twice, deliver and return, return
  twice, spend twice, refuse and record

### 19. One writer

- **Classes:**

| Class | Where | Does |
|---|---|---|
| `WriterLock` | `com.example.ledger.database` | the open connection that has the lock. Closing it frees the lock. It cannot be created without the lock |
| `WriterConnection` | `com.example.ledger.database` | opens the connection, asks for the lock every 100 ms, and gives this one connection to the repositories |
| `LedgerQueue` | `apis.ledger` | the requests that wait, each with its caller. At most 10,000 |
| `LedgerWriter` | `apis.ledger` | get the lock, take a group, save, answer, repeat |
| `RequestBatch` | `apis.ledger` | saves up to 500 requests together, and answers each caller |
| `SchedulingConfig` | `config` | lets Spring run the writer in one thread, and stop it after the server |
| `DatabaseUrlException` | `exception` | the URL of the database changes a setting that the writer needs, so the app does not start |
| `Reply` | `apis.ledger` | sends one answer, or fails the call. The thread that saves calls it, so no thread waits for each call |
| `WriterSizes` | `config` | the most requests in a batch and in the queue, and the most balances in memory |

- **`recordAll` takes the `WriterLock`**, so nothing can save without it
- **Spare or full queue:** the call fails at once with `UNAVAILABLE`, which is no answer for the caller. A new transfer is then
  `PENDING`, and the consumer tries again after 30 seconds, see [when the writer changes](decisions.md#when-the-writer-changes)
- **Lost connection:** say "not the writer" first, then empty the queue and answer all with `UNAVAILABLE`, connect again after a second, and ask for
  the lock as a spare. A call that joined the queue looks once more whether this instance is the writer, so none is left behind. The writer
  checks its connection before each batch, and every second while it is idle. A group that was being saved is not tried one by one, because its result is not known
- **The login and the driver** are the settings `spring.datasource.*`, and a password is not required. A class that makes the password at each login, such as a token of AWS IAM, is named in the URL with `authenticationPluginClassName`. The URL has to start with `jdbc:postgresql:`. The AWS wrapper driver, `jdbc:aws-wrapper:`, is refused, because it reads the time limits in milliseconds and not in seconds
- **The URL of the database** cannot change a setting that the writer needs: the app does not start. A statement ends after 10 seconds, whatever the URL says. The loggers that
  write the URL are off, because it can have a password
- **Settings of the connection:** a dead machine loses the lock after about 6 seconds, through the TCP keepalive settings. A read
  gets no answer for 5 seconds: the connection is closed. That limit is for answers only. A send that hangs ends when Linux gives up, after about 15 minutes. PostgreSQL has ended the connection long before, after 6 seconds when the network is gone and after 10 seconds when it looks alive and the save does not go on (`transaction_timeout`). So the spare writes, and the stuck instance can save nothing. An app that is
  frozen says nothing for 10 seconds, and PostgreSQL ends its connection. One that freezes while its commit waits for the standby keeps the lock until the standby is back. The spare could save nothing in that time either. The driver connects only to a server that takes writes. A row that someone else locks fails the group after 2 seconds. The limits for a connection, an answer, a row, a statement, a save and a frozen app are settings, `ledger.writer.*`. The app does not start with one that would hurt a healthy writer or let a frozen one keep the lock
- **A group that fails** answers all its callers with `UNAVAILABLE`. An answer that cannot be delivered does not stop the others
- **After an error of Java,** such as no memory left, the calls of the batch fail and the lock is free, so the spare takes over. Spring logs it, and runs the writer again after a second. Then
  this instance is the spare
- **Health:** the app says that it runs, and separately for `ledger.v1.Ledger` whether it is the writer. A spare is healthy, so
  a rollout does not wait for it
- **Shutdown:** the server takes no more calls and waits for the answers to those that it has. Then Spring stops the writer, waits up to 15 seconds for the last save, and the lock is free
- **Two writers in a test:** the lock has a number. The app always uses the same one, and only a test can create a second lock with another. So the two-writer
  tests of 18 go on without a switch in the app
- **A repeat waits for the standby too:** a group that has nothing to save, but answers what was saved before, runs `pg_logical_emit_message(true, 'ledger', '')`
  before its commit. PostgreSQL then waits as for a payment, see [the database](decisions.md#the-database-of-the-ledger). With one server it waits only for its own disk.
  An error that comes from what is saved, such as other amounts, does not need it, because it moves nothing on
- **Removes the lock of a transfer:** the queue makes all requests take turns, so nobody is left to wait for. The lock of the writer now stops
  two first requests of one transfer, one refused and one recorded, with other senders, currencies or amounts. On one server, PostgreSQL gives it to one connection only. So a second instance, started by
  mistake, cannot save. For two servers, see [the database](decisions.md#the-database-of-the-ledger). The checks of 18 alone do not see such a pair, when it changes no balance in common, or when other money has brought the balance back to what it was. Tested without the lock of a transfer, with a payment in USD and one in EUR of one transfer at once, on tables that did not have the rule of 25 that a payment takes its money once: one writer took money twice in 0 of 20,004
  transfers, and two writers whose own lock was switched off in 149 of 8,466
- **Each save asks for the lock again,** in a statement of its own before any read, with `pg_try_advisory_xact_lock`. While another connection has the lock, it is refused. Then this instance is not the writer,
  and saves nothing. A pooler could otherwise give two instances the lock through one shared connection, and let them save through others
- **The writer sets `synchronous_commit` to `on`** for its connection. With `off` or `local`, a commit does not wait for the standby, and PostgreSQL gives no warning
- **A commit with a warning** is not confirmed (`CommitNotConfirmedException`): the writer sends its requests again one at a time, which waits for the standby, and then the callers get their answer. When the connection is lost they get `UNAVAILABLE`, and their repeat waits. PostgreSQL gives
  one when someone cancels the wait. The lock is not lost, so this instance stays the writer. The cached balances are cleared, as after every save that fails. The log
  has the code and the text of the warning. See [4q](dependencies.md) for all warnings of a commit. Older
  warnings of the connection, such as those from connecting, are cleared before the commit, so they do not count. The writer sets `client_min_messages` to `warning`, because a default
  of `error` would hide it
- **Removes:** the connection pool of this app.
- **Tests:** the race tests of 3, through the queue; two instances, of which one writes; the writer stops, and the spare takes over; the connection is cut before, during
  and after a save; a full queue; a call that joins while the lock is lost; an error of Java during a save; a row that someone else locks, after which the writer still has its lock; a commit whose wait is cancelled, and one after an older warning; a save while another connection has the lock; a database whose default for `synchronous_commit` is `off`; a shutdown with a full queue; two groups while one is saved; a network that goes silent, during an answer and during a send; an app that is frozen; a database that takes no writes

### 20. Cache the balances

- **Class:** `CachedBalances` in `models.accountbalance`. `AccountBalanceService` has it, so whoever needs balances asks the service, and it reads only those that
  are not cached. A new writer clears it first, because another instance can have changed balances since. What a save changes is cached only after the transaction has returned
- **Reads:** a group reads only the balances that are not cached
- **Limit:** 100,000 balances. The one used longest ago goes first. There is no time limit, because only the writer changes a balance
- **A failed save** throws all of them away. A balance that was changed by hand is an `ERROR` in the log, and the next try reads the new one
- **Cached wrongly:** a balance is changed, and a payment refused, only if the database still has the cached one. So a wrong one costs a failed save and never money
- **Tests:** a second payment; a failed save; a balance changed by hand, for a payment that is recorded, for one that would be refused, and for one that would not fit; the limit

### 25. Debits and credits

- **What:** [bookkeeping](decisions.md#bookkeeping), in place of holds. One transaction for each movement, two entries for each transaction, and an account for each person outside
- **Changes:** the contract, which no app uses yet, and `V1`, because nothing is deployed
- **Classes:** `LedgerAccount`, `RecordedPayment` and `ClientId` in `models.ledger`; `AccountService` and its repository, which open the accounts of people outside
- **Rules of the database:** the same product, id and two accounts only once; a payment takes its money from a customer once; money leaves transit once
- **The currency of the receiver** is a column of the transaction, `receiver_currency`. `deliver` has to match the one of `send`
- **The bank that will pay someone outside** is a column too, `paying_bank`, on the transaction of `send`. `deliver` has to name the same bank
- **No names in the log:** `logServerErrorDetail=false` for the driver, and a wrong field of a person is named without its value
- **What only the lock of the writer protects:** a payment that one writer refuses and another records, when the two requests name other senders, currencies or amounts
- **Tests:** each request, in one currency and in two; a statement; two people with the same account number; two writers at once, without a shared lock, that deliver and return, or send
  and pay in another currency; an error of the database that does not say who was paid

### 21. Bad requests and slow callers

- **A group that fails** is saved again one request at a time. So one bad request does not fail the others.
  When the connection or the lock is lost, nothing is saved again: the callers send their requests again
- **A request that breaks the writer:** requests are worked out one at a time, before anything is saved, so the writer knows which one it
  was. That request gets an error, which the transfer side does not send again at once, and calls a person for (L23). If it used up the
  stack, the writer goes on with the others. After any other `Error`, such as no memory, the others fail with
  `UNAVAILABLE`, the lock is free, and the other instance takes over
- **A repeat that breaks the writer,** of a request that the ledger has recorded or refused, gets no answer: "error" would say that nothing was
  recorded. All callers of the group get `UNAVAILABLE`, and the writer starts again
- **It is not repeated for ever:** the job of manual confirm asks without working the request out (L46), and closes a first step after 15
  minutes. Until then the job sends the step again every 5 minutes. That interrupts the writer once each time.
  A new transfer can also stop it twice at the start, see [answers](decisions.md#answers-of-the-ledger)
- **Accepted risks:** a later step, such as `DELIVER`, is never closed, so it can go on like that every 5 minutes until a person has fixed the cause. To
  hold it back needs a mark on the transfer, so a new column. And when the app is killed from outside while it works one out, it cannot answer, so
  the request comes again. The signal for both is the number of restarts
- **A caller that stopped waiting:** its request is dropped before each try. One that stops during a save can still be recorded. The repeat gets the answer. The library ends the `Context` of a call when it is cancelled and when its
  deadline passes, and the ledger looks at that
- **The answer** of a request that breaks the writer is `OUTCOME_ERROR` with `REASON_INVALID_REQUEST`
- **Tests:** a request that always fails among good ones; one that uses up the stack, and one that uses up the memory, each among good ones; the repeat of a recorded and of a refused request that the ledger fails on; a deadline that passes in the queue

### 24. Logs and metrics of the ledger

- **What:** the rows of [logs and metrics](decisions.md#logs-and-metrics) that start with `ledger.`, except the two of the client, which come in 12. The
  rows with `steps.` come in 7 and 14
- **`Metrics`** gets a timer, a distribution and a value that is read. A timer has the limits of the histogram. The distribution has its own,
  1, 5, 20, 100, 200 and 500, for the size of a group
- **Settings**, in one file of the `metrics` module that each app imports: the histogram for `grpc.server` and `grpc.client`, seconds as the unit, and the id
  of the instance. How often they are sent is a setting of each app. The metrics of today, such as `exchange.rates.age`, change to seconds too. Nothing reads them yet
- **`ledger-service`** depends on `metrics`, and imports `Metrics` by name, as it does `Database`. Spring then times each gRPC call by itself
- **No names:** `core.properties` sets `logServerErrorDetail=false` for the driver. `ledger-service` sets it in 25
- **Logs:** `transfer_id` is a field of the line, set by the thread of the call. `AnswerMapper` keeps writing the whole error.
  The lines of `LedgerServiceImpl` for recorded and refused move to the thread of the call. The existing lines of the other apps get the field too
- **Documents:** `README.md` says how to turn on JSON, and links to the dashboard table
- **Tests:** each metric after the event that it counts, with its tags; one failure for a failed batch, with each of its reasons, however many of its requests then fail alone; every counter is there at zero after the start; no tag has an id; two instances, of which
  the sum of `ledger.writer.active` is 1; a line is valid JSON with `transfer_id`; a request with a wrong amount, and a save that a check
  refuses, are in the log with their message and stack trace; a quote that a check refuses leaves no name or account number there; a lost connection with 100 callers writes one `WARN`; the histogram has the limit of 200 ms

### 22. The app that reads

- **Adds:** app `ledger-reader`, with a pool of at most 5 read-only connections for each instance, a setting, so that many reads cannot take the database from
  the writer. It listens on port 9091. Its own database user comes in 16, with a limit for all instances together. It has `LedgerController`, and a service and a
  repository each for `Ledger` and `AccountBalance`. It has no migrations. It depends on
  `metrics`, with the settings of 24
- **Contract:** `FindBalances` and `FindEntries` move from the service `Ledger` to a new one, `LedgerReader`. No app calls them yet
- **Package:** `com.example.ledgerreader`, next to `com.example.ledger` and not inside it, because the layer rules allow no folder
  between. It gets its own run of the architecture rules, and the null checks cover it
- **Statements:** one for the balances of an account; one for its entries with the names of the other accounts, newest first, sent as they are read
- **Not cached:** each read goes to the database, so it shows a payment as soon as the writer has answered
- **Tests:** two currencies; an unknown account; an account without entries; many entries; a caller that stops reading; a write fails

### 23. Test load and failures

- **Adds:** the folder `load` with one command. It starts two PostgreSQL servers, the second a standby of the first, two instances of the writer and two of the
  reader. The callers are k6. It is not part of the build, because it takes minutes and its speeds depend on the machine
- **After each case** it checks: every payment that a caller was told is recorded is there once, and every balance matches its entries
- **Load:** payments in one currency and in two; send, then deliver or return; and each of these while many balances are read. It reports
  the payments a second, and the share of answers later than 200 ms
- **Failures:** the writer is killed; its connection is cut; the database stops for 10 seconds
- **A lost database**, with `synchronous_standby_names` set: the standby stops receiving, the first server is killed 2 seconds later, and the standby takes over with
  the setting emptied. In those 2 seconds no caller is told that a payment is recorded. None that a caller was told of may be missing, and the writer finds
  the new server and saves again. The same case without the
  setting must lose some, or the test proves nothing. Another case: a payment waits while the standby is away, the first server restarts, and the payment is repeated. It is
  not answered until the standby is back. Without the mark it is answered at once, or the test proves nothing. A third case: the standby stops, payments wait, and go on when it is back
- **Not covered:** separate machines, the network between them, and which of two standbys takes over

### 4. Ledger service: confirm

- **`Confirm`:** takes up to 100 requests, each as in `Record`, and whether to close it when it is missing. The
  answer for each is recorded, refused, missing or error
- **Statements:** the 100 requests go through the queue and are saved like any group. To close a missing one, insert the refusal, and lock the
  balance of its sender, so that no first request changes it at the same moment. Anything else changes nothing, but an answer that is
  recorded or refused waits for the standby, as a repeat does in 19
- **Looks first,** without working the request out: a `pay` or a `send` is there when a customer paid, a `deliver` when the money left transit for the receiver, and a `return` when the
  sender got it back. Only a `pay` and a `send` can be closed, and closing saves a refusal of the payment

- **When it is saved**, the request is worked out to compare the amounts. A repeat has the same amounts, so it was worked out before without harm. **When it is not**, the answer
  is refused if the transfer has a refusal, else missing, or closed. So a request that breaks the writer does not break it here
- **Closing** happens only when nothing at all is saved for the transfer. Otherwise it is an error, because a refusal next to money in transit would keep
  it there. Asking to close one that cannot be closed is an error too, `INVALID_REQUEST`
- **No balance for the sender:** there is no row to lock, so the answer is `UNKNOWN_ACCOUNT`, and nothing is closed
- **Classes:** the queue takes a `LedgerQuestion`, a sealed type: record, look, or look and close. `LedgerAnswer` gets `Missing`
- **Tests:** before and after the first request; the same question twice; after a refusal; two currencies; a question and the first request at
  the same moment; a late one; other amounts; a sender without a balance; closing a `pay` when a `send` is saved; closing a `deliver`; 101 requests; a missing request that would
  break the writer

### 5. Columns for a waiting step

- **Migration `V20`:** add `waiting_step` and `waiting_since`, both empty or both set. Replace the route and reason
  constraints as [decisions.md](decisions.md#data) says: a reason is allowed with `RETURN` too. Add an index on the waiting
  rows
- **Tests:** `UpgradeSpec` on existing rows; `DatabaseRulesSpec` for each combination that is not allowed

### 6. Waiting transfer in the model

- **Adds:** the sealed state `WaitingTransfer`. It has its step and the state it becomes, and gives that state to
  `TransferMovement` and `customerBalances`. So a waiting `PAY` pays the receiver, not our account for money in transit
- **Changes:** `TransferRow.from` and `ReasonCodes.failureOf` lose their `default`, so a state that they do not handle does
  not compile. A waiting scheduled transfer uses the rate in its row, not the one of the quote
- **Tests:** each row of the [steps](decisions.md#steps) with each answer; a row restored in each state gives the same ledger
  transactions; a waiting `PAY` credits the receiver

### 7. Consumer

- **Adds:** module `steps` with the [retry rule](decisions.md#retries): the listener, one retry topic for each delay, and the
  limit. An app gives it a `StepHandler` with its delays, as it gives a `Job` to the `jobs` module. Without one, there is no listener
- **Topics:** the main topic and each retry topic get 3 copies and `min.insync.replicas=2`, from settings. A test and a local
  run use 1
- **Build:** `steps` joins `architecture/build.gradle` and `gradle/coverage.gradle`, and its `config` package counts for
  coverage, as in `jobs` and `metrics`
- **Adds:** app `transfer-consumer`, whose only handler calls `TransferService.carryOut(id)`
- **Statements:** read the transfer. If it waits: lock it, lock the balances, update them, insert the transactions and
  entries, update the transfer
- **Metrics:** the scheduler reports `steps.oldest.age`, and the consumer `steps.exhausted` and `steps.duration`. For the last, `TransferService.carryOut` returns the
  step that got its final answer, and since when it waited. So `TransferServiceImpl` needs no sixth dependency. All use the existing `metrics` module
- **Build rules:** `@KafkaListener` counts as an event consumer, as `@EventListener` does today
- **Tests**, with the Kafka of Spring's test library: a message twice, a step already done, each delay, no fourth try, a
  failure after the last try, and the start of an app with and without a handler
- **Size:** when it gets larger than 4 points, the module goes first, with a handler for tests, and the app follows

### 8. Debezium

- **Migration `V21`:** a publication with only `id` and `waiting_step`. PostgreSQL only, so H2 skips it
- **Adds:** the settings of Debezium Server: `column.include.list`, `snapshot.mode=no_data`, no automatic publication, a
  heartbeat. Rows without a step are sent too, and the consumer skips them
- **CI:** a job with PostgreSQL, Kafka and Debezium that repeats the four cases of the
  [probe](dependencies.md#probe), and carries one waiting step from the row to the ledger
- **To run it:** Debezium's user needs `REPLICATION` and may read the two columns. The process is restarted when it exits

### 9. New transfers

- **Changes:** `TransferServiceImpl.create`. First transaction: lock the quote, find its transfer, insert it as waiting.
  Second: `carryOut`
- **Tests:** a crash between the two transactions, refused with `AM04`, the same quote after a refusal, 20 at once. The
  tests of `TASK.md` line 61 change to the new rule
- **Removed:** sending a quote again after `422`, see [decisions.md](decisions.md#what-changes-for-the-api)

### 10. Bank events

- **Changes:** `BankEventServiceImpl.receive` saves the event and the step. What happens
  while a step waits is in [decisions.md](decisions.md#a-bank-event-while-a-step-waits)
- **Tests:** each order of events, each event with each waiting step, a repeat of an event, the reason while `RETURN` waits

### 11. Scheduled transfers

- **Changes:** `TransferServiceImpl.sendScheduled` saves the rate and the step. `findDueIds` skips waiting rows
- **Tests:** a rate that changes between two tries, two instances of the scheduler, a rate below the limit

### 12. Client of the ledger service

- **Adds:** `LedgerClient` in `clients`: one channel to the writer and one to the reader. The first knows all instances of `ledger-service`, uses `round_robin`, and asks each for the health of `ledger.v1.Ledger`,
  so calls go only to the writer. It has a deadline per call from a setting (200 ms), retries off. Its answers are recorded,
  refused, error, or no answer. It turns a transfer and its step into one of the four requests. A [circuit breaker](decisions.md#circuit-breaker) from `resilience4j-circuitbreaker` 2.4.0,
  without its Spring starter, stands before each call, with one for the writer and one for the reader. It sends `ledger.calls` and
  `ledger.breaker.open`, and writes one line when a breaker opens or closes. `grpc.server` says how long each call took in the ledger, because the client stops looking
  after 200 ms
- **A writer whose machine is gone:** the connection stays open, and calls to it get no answer. So the client sends a keepalive ping after 10 seconds
  without data, and gives the connection up after 2 more. gRPC has this off by default. The server allows a ping every 5 seconds, because
  its default of 5 minutes would make it close the connection. This changes the settings of `ledger-service` and `ledger-reader` too
- **The breaker of the writer** waits 1 second when it is open, and that of the reader 10
- **Tests**, with a ledger inside the test: two instances, of which the writer changes, after which calls are answered again within 2 seconds; a writer
  that goes silent with its connection open; a connection with only the health
  watch on it, which stays open for 5 pings; too slow, down, answered after the deadline, an error; the breaker opens, tests with 3
  calls and closes; a refusal does not open it

### 13. Switch

- **Starts empty:** no balance or entry is copied, because nothing is deployed. An environment that has transfers needs a
  copy of both first, which is not part of this plan
- **Changes:** `TransferServiceImpl` uses `LedgerClient` in place of `AccountBalanceService` and `LedgerService`, so it goes
  from 5 to 4 dependencies. Accounts and the currencies of a quote are read from the ledger
- **Statements of a step:** read the transfer; call; lock the transfer, and save the answer if it still waits for that
  step. No transaction is open during a call
- **Removed** from `core`: the services and repositories of the ledger and the account balances, and `TransferMovement`,
  because the ledger does the bookkeeping
- **Tests:** all API tests with a ledger that has its own database. After each one, both sides must agree. Also no answer,
  a late answer, and an error

### 14. Manual confirm

- **Adds:** to `steps`, the job that asks: how often, and the limit of each step. It runs through the existing `jobs` module. `scheduler`
  gives it a handler that calls `TransferService.confirmWaiting`. Without one, there is no job. So `scheduler` does not
  listen to Kafka, and `transfer-consumer` does not ask. For the call, `LedgerClient` gets `confirm`, with its
  own deadline of 5 seconds and no circuit breaker. `withoutRedis` is `RUN`
- **Metrics:** `steps.overdue`, read from the database at each export, and `steps.duration` for the steps that the job settles
- **Threads:** the scheduler gets two, so that a long run does not hold up scheduled payments
- **Changes:** the consumer skips a first step older than 15 minutes
- **Statements:** read the steps that have waited for more than 5 minutes, 100 at a time by id; call; for each answer
  lock the transfer, and save it if it still waits for that step. No transaction is open during the call. The count of the steps past
  their limit comes first
- **Tests:** each row of [manual confirm](decisions.md#manual-confirm); a missing first step just under and
  just over 15 minutes; the limit of each step; a late first step after the close; the job and the consumer
  at the same moment; the ledger down; the start of both apps; more than 100 rows; a full call slower than 200 ms; a step long past its limit is still asked for; a lost message; a first step
  that the job closes in time is never reported to a person; a second instance that does not run the job reports the same number

### 15. Old tables

- **Migration:** drop `ledger_entries`, `ledger_transactions`, `balances`
- **Tests:** `UpgradeSpec`

### 16. Database users

- **Migrations:** each database has a container of its own, made from `flyway/Dockerfile`. No app has Flyway
- **Users:** they are created outside the repository. The README lists what each one needs, and `PermissionsSpec` tests it
- **Tests:** when the reader has all its connections, the writer still gets one
- **The lock of the writer:** by default PostgreSQL lets every user take advisory locks, also one that can only read. In the database of the ledger, only
  `ledger-service` and the migrations keep that right, because Flyway takes one too. All others lose it with `REVOKE EXECUTE` on every function of advisory locks.
  So neither the reader nor Debezium can stop the writer. CI tests that each of them is refused
- **Connections:** every user has a limit, a setting, and a test checks that they add up to less than `max_connections` less the 3 that PostgreSQL keeps. That of the writer
  has room for two instances, a rollout, and a connection that is still waiting for the standby. That of the reader is 50, which is enough for 10 instances. More instances need a higher one, or the new instance is refused

| User | Read | Write |
|---|---|---|
| `transfer-service` | users, accounts, quotes, transfers, bank events, exchange rates | insert quotes, transfers, bank events; update the state of transfers; update one column of quotes, only because the lock needs it |
| `scheduler` | quotes, transfers, exchange rates | update the state of transfers, and the same column of quotes |
| `transfer-consumer` | quotes, transfers | update the state of transfers, and the same column of quotes |
| `exchange-rates` | exchange rates | insert exchange rates |
| `ledger-service` | all tables of its database | insert transactions, entries, refusals; open an account outside; update the amount of a balance |
| `ledger-reader` | accounts, balances, transactions and entries of the ledger | none |
| Debezium | two columns of transfers | none |
| `migrations` | all | owns the tables |

## After this plan: the account service

Who a customer is does not belong to a transfer. Once the ledger is split off, customers get a service of their own. It has
its own plan, and no pull request above depends on it.

| Service | Owns |
|---|---|
| Account service | the customer: name, address, bank, and which accounts they have |
| Ledger service | the money: accounts by id and currency, balances and entries |
| Transfer service | the transfer: quote, state and steps. It keeps only account ids |

- **The transfer service** asks the account service for a name and address when a bank needs them
- **The ledger** never calls the account service, so money can move while that is down. The account service tells the ledger
  once, when an account is opened

## Existing code

Found on `main` with two independent searches.

| Search | Files in production code |
|---|---|
| First: uses of the ledger and balance types and their exceptions | 27 |
| Second: the words ledger and balance | 26 |
| Only in the second | 2: `AccountRepositoryImpl` reads the currencies from `balances`. `Account` only names them in a comment |

The first finds three files that the second misses, because their names join the words. That makes 28 files to change.

For 17 to 24, two searches of `ledger-service`, the build and the documents found 9 classes of the ledger to change,
and 3 places in the build that list the apps. `core` has classes of the same names. They stay as they are until 13.

| What | Where | What happens to it |
|---|---|---|
| Ledger and balance services and repositories | 8 files in `core` | removed in 13 |
| Ledger and balance types | 7 files in `core` | shared ones move in 1. `TransferMovement` goes in 13, `PostedEntry` stays |
| Transfer states and service | 6 files in `core` | changed in 6, 9, 11 and 13 |
| Account API | 3 files in `transfer-service` | changed in 13 |
| One transaction for transfer and money | create, scheduled send, bank event | split in 9, 10 and 11 |
| Foreign keys from the ledger to `transfers` and `accounts` | `V3` lines 11 and 21, `V11` line 7, `V16` line 26 | gone in 15. The ledger has its own to its accounts |
| Tests that need the ledger | 16 classes: the 14 that extend `ApiSpecification`, `RestartSpec`, `SchedulerApplicationSpec` | changed in 13 |

**Reused:** `TransferMovement` until 13, `Database`, `metrics`, the ISO reason codes, the test fixtures. `jobs` runs the job
of manual confirm. It works on a timer, so it does not fit a consumer.

## Security check

| Connection or data | Now | Before a deployment |
|---|---|---|
| Apps to the ledger | plain gRPC on a private port | mutual TLS, and only our apps may call |
| A send of the ledger to PostgreSQL that hangs | Linux gives up after about 15 minutes, `tcp_retries2=15`. Until then the stuck instance still says that it is the writer | `net.ipv4.tcp_retries2=5` for the container of the ledger, which was 14 seconds in a test with a network that was cut |
| Apps and Debezium to PostgreSQL | as today | TLS with a checked certificate. Debezium's default, `prefer`, falls back to plain text |
| Apps and Debezium to Kafka | plain, for tests only | TLS and a user per app |
| Passwords | environment variables, none in the repository | the same, or a token of AWS IAM for each login of the ledger |
| Message to Kafka | only an id and a step | the same |
| Call to the ledger | account ids and amounts. A `send` to someone outside also has their name, bank and account number | the same, and only over mutual TLS, as above |
| The lock of the writer | only the user of `ledger-service` can save, so an app with another user cannot. No other user is made for this database yet | the same, no other app can take the lock, see [16](#16-database-users), and no pooler such as PgBouncer between them |
| Input of the ledger | required fields, currency and decimals are checked where the call arrives | the same |
| New libraries | fixed versions, checksums, and the existing scan in CI | the same |

## Audit of this plan

| Checked against | Result |
|---|---|
| Two searches of the code | PASS, see above |
| Rules of the build: layers, 5 dependencies, 200 lines, one repository per service, no unused methods | PASS. Two lists get stricter, in 3 and 7. None is loosened |
| Published docs of each dependency | PASS. What the docs do not say was tested |
| Industry practice | PASS. Two departures, with their reasons, in [ADR 0001](adr/0001-split-the-ledger.md) and [ADR 0002](adr/0002-one-writer.md) |
| Security | PASS for local use. The gaps before a deployment are listed above |
| Each requirement has a pull request | PASS |
| 17 to 22 against a test version of the writer | PASS, see [ADR 0002](adr/0002-one-writer.md). Not tested: a deployment, separate machines, and what [23](#23-test-load-and-failures) adds: a writer that finds a new main database, reads during payments, and bank payments under load |
| A separate reviewer, against the code | Five rounds, 45 findings, all fixed in this text. For 17 to 23: six rounds, 53 findings, all fixed |
