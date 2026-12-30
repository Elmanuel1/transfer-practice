# Plan: the ledger as its own service

Each pull request keeps the build green and changes one thing. Steps 1 to 3, 17 to 21 and 25 are built. The code that the others start from is `main` at `84024eb`.

## Order

1. **24a to 24c, 22a, 22b, 23a, 23b, 4a, 4b** finish the ledger: its metrics and logs, the app that reads, the tests under load, and the question what the ledger has. Nothing calls it.
2. **26, 5, 6, 7a, 7b, 8a, 8b** prepare the transfer side: tests on PostgreSQL, the waiting request, the consumer and Debezium. No row waits yet.
3. **9 to 11** move one operation at a time to "save first, then record", still on the ledger tables in the same
   database. Here the behaviour changes.
4. **12a, 12b, 13a to 13c, 14** switch to the ledger service, and add the job of manual confirm.
5. **15 and 16** remove the old tables, and limit what each user of the databases can do.
6. **27** saves a bank payment as in progress once its money is taken, and gives back money that was confirmed too late.

- **No real customers from 9 until 14 is deployed.** A request whose 3 tries all fail keeps waiting, the metric shows it, and nothing settles it before the job of 14. The job
  cannot come first, because before the switch the ledger service does not have the payments, and would close them.
- **Migrations and apps are deployed apart.** A migration that adds something goes before the app that uses it, and works with the app that runs. One that removes something goes after the
  last app that uses it has stopped. Rights are given by the administrator before the app that needs them.
- **Each pull request that changes the API** also changes `TASK.md` and the other documents.

## Pull requests

Points are an estimate, with 4 as the most for one pull request.

| # | What it does | Points | Requirements |
|---|---|---|---|
| 1 | Move the shared types to the modules `ledger-model` and `database` | 2 | none, no behaviour change |
| 2 | Add the contract of the ledger service | 2 | none, not used yet |
| 3 | Add the ledger service, which records a request | 4 | L12, L13, L14, L32 |
| 17 | Test the ledger on a real PostgreSQL | 2 | none, only tests |
| 18 | Save a batch of requests at once, with checks in place of row locks | 4 | L33, L34, L35 |
| 19 | Let one instance write, without row locks | 4 | L35, L36, L37, L38, L41, L51 |
| 20 | Cache the balances in the writer, in one pull request with 19 | 2 | L39 |
| 25 | Record each movement as a debit and a credit, also for people outside | 4 | L53, L54, L55, L56 |
| 21 | Handle a bad request and a slow caller | 2 | L40, L42, L45 |
| 24a | Share the settings for metrics | 2 | L43 |
| 24b | Add the metrics of the ledger | 3 | L43, L49 |
| 24c | Add the logs of the ledger, and answer callers on other threads | 3 | L48 |
| 22a | Share the test database of the ledger | 1 | none, only tests |
| 22b | Add the app that reads balances and entries | 3 | L44, L58 |
| 23a | Test load and a failing writer with one command | 3 | none, only tests |
| 23b | Test a lost database | 2 | none, only tests |
| 4a | Let the queue take a question | 1 | none, no behaviour change |
| 4b | Let the ledger service say what it has for a request | 3 | L15, L16, L26, L46, L57 |
| 26 | Test the transfer apps on PostgreSQL | 3 | L48 |
| 5 | Add the columns for a waiting request | 2 | none, not used yet |
| 6 | Add the waiting transfer to the model | 3 | none, not used yet |
| 7a | Add the module for retries | 3 | L9 |
| 7b | Add the app that carries out waiting requests | 4 | L8, L18, L50 |
| 8a | Add the publication | 1 | L19 |
| 8b | Send waiting requests to Kafka with Debezium | 4 | L19, L20 |
| 9 | Save a new transfer first, then move its money | 4 | L1, L2, L4 |
| 10 | Carry out bank events through the consumer | 3 | L5, L24, L25 |
| 11 | Carry out scheduled transfers through the consumer | 3 | L6, L7 |
| 12a | Add the client of the ledger service | 3 | L47, not used yet |
| 12b | Add the circuit breaker | 2 | L30, not used yet |
| 13a | Run the ledger in the tests of the transfer apps | 2 | none, only tests |
| 13b | Use the ledger service for all money | 4 | L2, L3, L11, L17, L23, L25, L58 |
| 13c | Remove the old ledger types | 1 | none, no behaviour change |
| 14 | Settle the transfers in manual confirm with a job | 4 | L10, L27, L28, L29, L30, L31, L50 |
| 15 | Drop the old ledger tables | 1 | none |
| 16 | Limit the locks and connections of each database user | 2 | L21, L44, L52 |
| 27 | Save a bank payment as in progress once its money is taken | 3 | L3, L59, L60, L61 |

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
  names until 13c and 15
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

### 18. Save a batch of requests at once

- **Changes:** `LedgerService.record(request)` becomes `recordAll(requests)`. Until 19 the controller passes a batch of one
- **Classes:**

| Class | Where | Does |
|---|---|---|
| `Batch` | `models.ledger` | decides about the requests in order, in memory. A later request sees the ones before it. It has one answer for each request, and what has to be saved: changed balances, new transactions and new refusals. It uses `Bookkeeping` as it is |
| `PaymentHistory` | `models.ledger` | what the ledger has for the transfers of the batch |
| `LedgerChangedException` | `exception` | a check found a difference |
| `WrongRequestException` | `exception` | what the exceptions for a wrong request have in common. `LedgerAnswer.Wrong` carries one |

- **Statements for a batch, in one transaction:**
  1. Read the balances of the customers that the requests name, and after them the transactions and refusals of the transfers: one statement each
  2. Update the balances of the customers of all requests that it records, in one statement, each only if it is still what was read. A sender whose balance stays
     the same is in it too, so its row is locked
  3. Insert the transactions, the entries and the refusals: one statement each
  4. For each refusal, read the balance of the sender again and compare it. Without a lock on its row, because only the writer changes a balance
- **The checks:** a difference in 2 or 4 undoes the whole batch. The caller of a batch of one gets a failed call, and repeats it
- **Order matters:** the balances are read before the transactions. A payment that another writer records in between is then either among the
  transactions, or it has changed the balance and the check fails. In the other order, one writer could refuse what the other has recorded.
  A later request, such as a return, names no customer, so its balance is read after the transactions. When two of them are saved at once, a rule of the tables stops the second one
- **Answers leave after the commit.** `inTransaction` returns only once the batch is committed. It throws when it is not, and inside a transaction that is open already
- **Wrong requests:** one that cannot be recorded gets its error, and the rest of the batch is saved. A balance that would not fit in the table is
  such an error
- **Two batches can block each other,** because PostgreSQL does not promise the order in which one `UPDATE` locks. PostgreSQL ends one of them, and its callers repeat. From 19 on only one
  batch is saved at a time
- **Tests:** the existing ones, where a call that fails is sent again, as a real caller does; a batch with a repeat, a refusal and an error; money that arrives and is spent in one batch; a balance
  changed by hand; two writers at once for each of: pay twice, deliver and return, return
  twice, spend twice, refuse and record

### 19. One writer

- **Classes:**

| Class | Where | Does |
|---|---|---|
| `WriterLock` | `com.example.ledger.database` | the open connection that has the lock. Closing it frees the lock. It cannot be created without the lock |
| `WriterConnection` | `com.example.ledger.database` | opens the connection, asks for the lock every 100 ms, and gives this one connection to the repositories |
| `LedgerQueue` | `apis.ledger` | the requests that wait, each with its caller. At most 10,000 |
| `LedgerWriter` | `apis.ledger` | get the lock, take a batch, save, answer, repeat |
| `RequestBatch` | `apis.ledger` | saves up to 500 requests together, and answers each caller |
| `SchedulingConfig` | `config` | lets Spring run the writer in one thread, and stop it after the server |
| `DatabaseUrlException` | `exception` | the URL of the database changes a setting that the writer needs, so the app does not start |
| `Reply` | `apis.ledger` | sends one answer, or fails the call. The thread that saves calls it, so no thread waits for each call |
| `WriterProperties` | `config` | the most requests in a batch and in the queue, and the most balances in memory |

- **`recordAll` takes the `WriterLock`**, so nothing can save without it
- **Spare or full queue:** the call fails at once with `UNAVAILABLE`, which is no answer for the caller. A new transfer is then
  `PENDING`, and the consumer tries again after 30 seconds, see [when the writer changes](decisions.md#when-the-writer-changes)
- **Lost connection:** say "not the writer" first, then empty the queue and answer all with `UNAVAILABLE`, connect again after a second, and ask for
  the lock as a spare. A call that joined the queue looks once more whether this instance is the writer, so none is left behind. The writer
  checks its connection before each batch, and every second while it is idle. A batch that was being saved is not tried one by one, because its result is not known
- **The login and the driver** are the settings `spring.datasource.*`, and a password is not required. A class that makes the password at each login, such as a token of AWS IAM, is named in the URL with `authenticationPluginClassName`. The URL has to start with `jdbc:postgresql:`. The AWS wrapper driver, `jdbc:aws-wrapper:`, is refused, because it reads the time limits in milliseconds and not in seconds
- **The URL of the database** cannot change a setting that the writer needs: the app does not start. A statement ends after 10 seconds, whatever the URL says. The loggers that
  write the URL are off, because it can have a password
- **Settings of the connection:** a dead machine loses the lock after about 6 seconds, through the TCP keepalive settings. A read
  gets no answer for 5 seconds: the connection is closed. That limit is for answers only. A send that hangs ends when Linux gives up, after about 15 minutes. PostgreSQL has ended the connection long before, after 6 seconds when the network is gone and after 10 seconds when it looks alive and the save does not go on (`transaction_timeout`). So the spare writes, and the stuck instance can save nothing. An app that is
  frozen says nothing for 10 seconds, and PostgreSQL ends its connection. One that freezes while its commit waits for the standby keeps the lock until the standby is back. The spare could save nothing in that time either. The driver connects only to a server that takes writes. A row that someone else locks fails the batch after 2 seconds. The limits for a connection, an answer, a row, a statement, a save and a frozen app are settings, `ledger.writer.*`. The app does not start with one that would hurt a healthy writer or let a frozen one keep the lock
- **A batch that fails** answers all its callers with `UNAVAILABLE`. An answer that cannot be delivered does not stop the others
- **After an error of Java,** such as no memory left, the calls of the batch fail and the lock is free, so the spare takes over. Spring logs it, and runs the writer again after a second. Then
  this instance is the spare
- **Health:** the app says that it runs, and separately for `ledger.v1.Ledger` whether it is the writer. A spare is healthy, so
  a rollout does not wait for it
- **Shutdown:** the server takes no more calls and waits for the answers to those that it has. Then Spring stops the writer, waits up to 15 seconds for the last save, and the lock is free
- **Two writers in a test:** the lock has a number. The app always uses the same one, and only a test can create a second lock with another. So the two-writer
  tests of 18 go on without a switch in the app
- **A repeat waits for the standby too:** a batch that has nothing to save, but answers what was saved before, runs `pg_logical_emit_message(true, 'ledger', '')`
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
  and after a save; a full queue; a call that joins while the lock is lost; an error of Java during a save; a row that someone else locks, after which the writer still has its lock; a commit whose wait is cancelled, and one after an older warning; a save while another connection has the lock; a database whose default for `synchronous_commit` is `off`; a shutdown with a full queue; two batches while one is saved; a network that goes silent, during an answer and during a send; an app that is frozen; a database that takes no writes

### 20. Cache the balances

- **Class:** `BalanceCache` in `models.accountbalance`. `AccountBalanceService` has it, so whoever needs balances asks the service, and it reads only those that
  are not cached. A new writer clears it first, because another instance can have changed balances since. What a save changes is cached only after the transaction has returned
- **Reads:** a batch reads only the balances that are not cached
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

- **A batch that fails** is saved again one request at a time. So one bad request does not fail the others.
  When the connection or the lock is lost, nothing is saved again: the callers send their requests again
- **A request that breaks the writer:** requests are worked out one at a time, before anything is saved, so the writer knows which one it
  was. That request gets an error, which the transfer side does not send again at once, and calls a person for (L23). If it used up the
  stack, the writer goes on with the others. After any other `Error`, such as no memory, the others fail with
  `UNAVAILABLE`, the lock is free, and the other instance takes over
- **A repeat that breaks the writer,** of a request that the ledger has recorded or refused, gets no answer: "error" would say that nothing was
  recorded. All callers of the batch get `UNAVAILABLE`, and the writer starts again
- **It is not repeated for ever:** the job of manual confirm asks without working the request out (L46), and closes a first request after 15
  minutes. Until then the job sends the request again every 5 minutes. That interrupts the writer once each time.
  A new transfer can also stop it twice at the start, see [answers](decisions.md#answers-of-the-ledger)
- **Accepted risks:** a later request, such as `DELIVER`, is never closed, so it can go on like that every 5 minutes until a person has fixed the cause. To
  hold it back needs a mark on the transfer, so a new column. And when the app is killed from outside while it works one out, it cannot answer, so
  the request comes again. The signal for both is the number of restarts
- **A caller that stopped waiting:** its request is dropped before each try. One that stops during a save can still be recorded. The repeat gets the answer. The library ends the `Context` of a call when it is cancelled and when its
  deadline passes, and the ledger looks at that
- **The answer** of a request that breaks the writer is `OUTCOME_ERROR` with `REASON_INVALID_REQUEST`
- **Tests:** a request that always fails among good ones; one that uses up the stack, and one that uses up the memory, each among good ones; the repeat of a recorded and of a refused request that the ledger fails on; a deadline that passes in the queue

### 24a. Shared settings for metrics

- **Settings**, in one file of the `metrics` module that each app with metrics imports: the histogram for `grpc.server` and `grpc.client`, seconds as the
  unit, and the id of the instance. How often they are sent is a setting of each app: 10 seconds for `ledger-service`, 1 minute for `exchange-rates`
- **Changes:** `exchange.rates.age` is sent in seconds. Nothing reads it yet. `ledger-service` depends on `metrics`, and gets `Metrics` with an `@Import`, because it is outside
  its package. Its tests turn the sending off, as those of `core` do
- **Also:** the lock file of `ledger-service`, and `NOTES.md`, which says milliseconds
- **Tests:** what an app sends to a collector has the limits, seconds as the unit and the id; Spring times a gRPC call by itself; two instances have two ids

### 24b. Metrics of the ledger

- **What:** the rows of [logs and metrics](decisions.md#logs-and-metrics) that start with `ledger.`, except the two of the client, which come in 12b, and the outcome
  "missing", which comes in 4b
- **`ledger.requests.unanswered`** has every reason for which a caller gets no answer. For a call that ends with `UNAVAILABLE`: not the writer, queue full, caller gone, and not saved. When the app itself failed on a call: failed
- **`ledger.batch.failures`** is counted where the whole batch is saved, and not where its requests are then saved alone. The reason is the one of the exception that ended the save.
  `java_error` is counted before the error leaves the writer
- **`Metrics`** gets a timer, a distribution and a value that is read. A timer has the limits of the histogram. The distribution has its own,
  1, 5, 20, 100, 200 and 500, for the size of a batch
- **`PendingRequest`** gets the moment at which it joined the queue, for `ledger.queue.duration`
- **Tests:** each metric after the event that it counts, with its tags; one failure for a failed batch, with each of its reasons, however many of its requests then fail alone;
  every counter is there at zero after the start; no tag has an id; two instances, of which the sum of `ledger.writer.active` is 1

### 24c. Logs of the ledger

- **The thread that saves gives its answers to other threads.** Today it sends the reply and writes the line itself, so a slow console slows the saving. The controller
  gets an executor of virtual threads, and the reply runs there. The app closes the executor after the queue, so each caller still gets its answer at a stop
- **`transfer_id`** is a field of each line about a payment, in the ledger and in `core`. The lines of `LedgerServiceImpl` for recorded and refused move to the reply
- **New lines:** this instance is the spare; the queue became full, once until it has room again
- **A lost connection** writes one `WARN`. Today the batch and the writer each write one
- **Documents:** `README.md` says how to turn on JSON, and links to the dashboard table
- **Tests:** a line is valid JSON with `transfer_id`; a request with a wrong amount, and a save that a check refuses, are in the log with their message and stack trace;
  a lost connection with 100 callers writes one `WARN`; a console that hangs does not stop the saving; a stop during a save answers the callers

### 22a. Share the test database of the ledger

- **Moves:** `LedgerDatabase` and the check that all books agree from the tests of `ledger-service` to its test fixtures, so that `ledger-reader` and 13a can use them
- **Tests:** the existing ones

### 22b. The app that reads

- **Adds:** app `ledger-reader`, with a pool of at most 5 read-only connections for each instance, a setting, so that many reads cannot take the database from
  the writer. It listens on port 9091 of `127.0.0.1`. It has `LedgerController`, and a service and a repository each for `Ledger` and `AccountBalance`. It has no migrations. It
  depends on `metrics`, with the settings of 24a, and hides the address and the values of the database in its logs as `ledger-service` does
- **Its database user** can only read `accounts`, `balances`, `ledger_transactions` and `ledger_entries`. The README lists it, and a `PermissionsSpec` tests it
- **Contract:** `FindBalances` and `FindEntries` move from the service `Ledger` to a new one, `LedgerReader`. No app calls them yet, so the change breaks nothing
- **`FindEntries` answers in pages** and not in a stream: the entries of an account before a given one, newest first, at most 500. A stream would hold a connection for as
  long as its caller reads, so 5 slow callers would stop all reads. The period in the contract goes, because no app asks for one and no index supports it
- **Package:** `com.example.ledgerreader`, next to `com.example.ledger` and not inside it, because the layer rules allow no folder between
- **Its own balance type,** with an available and a posted amount. `AccountBalance` in `ledger-model` has a held amount, which the ledger does not have
- **`Balance` in the contract** gets `posted_amount`, which is set only when the request has `with_posted_amount`. `amount` is the available one. See P18 in [decisions.md](decisions.md#decided-while-planning-open-to-veto)
- **At most 2 reads of the posted balance at a time** in each instance, a setting. One more is refused at once. So 3 of the 5 connections stay free for quotes and statements, however slow those reads are
- **Statements:** one for the available balances of an account; one for both, with joins and no subquery; one for a page of its entries with the names of the other accounts, which the index `ledger_entries_by_account` serves.
  Each ends after 1 second, a setting
- **Not cached:** each read goes to the database, so it shows a payment as soon as the writer has answered
- **Build:** `settings.gradle`, `gradle.properties` and `gradle/nullaway.gradle` for the package, `gradle/coverage.gradle`, `architecture/build.gradle` with a run of its own, lock files, and the tables of `README.md`
- **Tests:** two currencies; the posted balance after `pay`, `send`, `deliver` and both kinds of `return`, with and without a fee, and with another currency for the receiver; both balances of an account with 100,000 entries, before PostgreSQL stops the read; the available balance in time while more slow reads of the posted balance come than there are connections; an unknown account; an account without entries; 1,001 entries in three pages, also when a payment arrives between two of them; a read that takes too long; a write fails

### 23a. Test load and a failing writer

- **Adds:** the folder `load`, and a workflow of GitHub that runs when `load` changes, and by hand. It is not part of the build, because it takes minutes and its speeds depend on the machine
- **It starts** PostgreSQL, two instances of the writer and two of the reader. The apps run from their jars. PostgreSQL and k6 run in containers, with their versions
  fixed by digest and a limit on their memory
- **The callers** are k6. A caller finds the writer by asking both instances, and repeats a call that got `UNAVAILABLE` or no answer. SQL makes the customers, because no code does
- **After each case** it checks: every payment that a caller was told is recorded is there once, and every balance matches its entries
- **Load:** payments in one currency and in two; send, then deliver or return; and each of these while many balances are read. It reports
  the payments a second, and the share of answers later than 200 ms
- **One bad request in a batch:** how long the other requests wait while 500 are saved one at a time, and how many of their callers stop waiting. When most do, saving in halves is
  planned next
- **Failures:** the writer is killed; its connection is cut; the database stops for 10 seconds

### 23b. Test a lost database

- **Adds** to 23a a second PostgreSQL, a standby of the first. `WriterSpec` tests the wait for a standby with one server already. New here is a standby that takes over
- **A lost database**, with `synchronous_standby_names` set: the standby stops receiving, the first server is killed 2 seconds later, and the standby takes over with
  the setting emptied. In those 2 seconds no caller is told that a payment is recorded. None that a caller was told of may be missing, and the writer finds
  the new server and saves again. The same case without the setting must lose some, or the test proves nothing
- **A repeat:** a payment waits while the standby is away, the first server restarts, and the payment is repeated. It is
  not answered until the standby is back. Without the mark it is answered at once, or the test proves nothing
- **A standby that stops:** payments wait, and go on when it is back
- **Not covered:** separate machines, the network between them, and which of two standbys takes over

### 4a. Let the queue take a question

- **Changes:** the queue, the batch and the service take a `LedgerQuestion`, a sealed type. Its only case is to record a request. No behaviour changes
- **Tests:** the existing ones

### 4b. Ledger service: confirm

- **`Confirm`:** takes up to 100 requests, each as in `Record`, and whether to close it when it is missing. The answer for each is recorded, refused, missing or error
- **`LedgerQuestion`** gets the case `ToConfirm`, with whether to close a missing request. `LedgerAnswer` gets `Missing` and `Unanswered`
- **In order:** `Batch` answers a look at its place in the batch, from what was saved before and what the requests before it in the same batch do. So a request that is closed and
  recorded in one batch gets one result, in either order
- **Looks first,** without working the request out: a `pay` or a `send` is there when a customer paid, a `deliver` when the money left transit for the receiver, and a `return` when the
  sender got it back. When it is there, the amounts are compared, and other amounts are an error
- **Closing** saves a refusal of the payment. It takes no lock: one writer saves, and its batch gives the order. A sender without a balance is closed too, because the
  refusal names no account. Only a `pay` and a `send` can be closed. For the others the answer is an error, `INVALID_REQUEST`
- **A look saves nothing.** It searches for the account of someone outside, and never opens one
- **Statements:** the same as for any batch. An answer that is recorded or refused waits for the standby, as a repeat does in 19. A missing one does not
- **Each request has an answer of its own.** One that got none has the outcome "unspecified", and the call still succeeds. So one request that always fails does not stop the
  other 99. That also holds for a recorded request whose comparison uses up the stack: it alone gets no answer, and the writer goes on, because a look has changed nothing. After any other error of Java the writer starts again, as in 21. A full queue or a changed writer can also answer only a part. The next run asks again, and gets the same answers
- **Metrics and logs:** `ledger.requests` counts `Confirm` too, with the outcome "missing". An item with the outcome "unspecified" counts in `ledger.requests.unanswered`, by the reason why it got no answer, also when the call succeeds. A call with more than 100 requests writes one line, because all its answers are the same
- **Tests:** before and after the first request; the same question twice; after a refusal; two currencies; in one batch: close then record, record then close, and close twice; a
  late request after the close; other amounts; a sender without a balance; closing a `deliver`; 101 requests; a missing `send` to someone new opens no account; a batch with only missing requests does not wait for the
  standby; a missing request that would break the writer; one request without an answer among 100; a recorded request whose comparison uses up the stack, among 100

### 26. Test the transfer apps on PostgreSQL

- **Why:** the columns, the generated column and the publication of 5 and 8a need PostgreSQL. H2 would need a copy of each migration
- **Changes:** the tests of `core`, `transfer-service`, `scheduler` and `exchange-rates` use the container that `PermissionsSpec` uses already. Each app that a test starts has a schema of its own, and from 8a on a database of its own.
  `RestartSpec` starts its app twice on the same one
- **Removes:** H2 from the build, and the placeholder `stored` of the migrations
- **Personal data:** `core.properties` sets `logServerErrorDetail=false` for the driver, so a refused row does not reach the log
- **Tests:** the existing ones; a quote that a check of the table refuses leaves no name or account number in the log

### 5. Columns for a waiting request

- **Migration `V20`:** add `waiting_for` and `waiting_since`, both empty or both set, with an index on the waiting rows
- **The rules for route and reason:** `required_route` is a generated column with a foreign key to `quotes(id, route)`. Both are dropped and made again as
  [decisions.md](decisions.md#data) says. A reason is allowed with `RETURN` too
- **Order of deployment:** before 6. The apps that run do not name the new columns, so they go on
- **Tests:** `UpgradeSpec` on existing rows; `DatabaseRulesSpec` for each combination that is not allowed

### 6. Waiting transfer in the model

- **Adds:** the sealed state `WaitingTransfer`. It has its request, the state before it and the state it becomes. `TransferMovement` needs both, because a
  scheduled transfer that is delivered gives back what was held and pays the receiver
- **Changes:** `TransferRow.from` and `ReasonCodeCatalog.failureOf` lose their `default`, so a state that they do not handle does
  not compile. A waiting scheduled transfer uses the rate in its row, not the one of the quote
- **Rename:** `customerBalances()` becomes `accountBalances()`
- **A bank event** for a waiting transfer finds its bank too. Otherwise it would get `404` in place of the `409` of L24
- **A return while `DELIVER` waits** is kept from this step on (L25). An instance that refuses it with a final `409` would lose the money of the sender while 10 is deployed
- **Rights:** `transfer-service` and `scheduler` may update the two columns. This changes the table in `README.md` and both `PermissionsSpec`. The administrator gives the right before the app is deployed
- **Tests:** each row of the [requests](decisions.md#requests) with each answer; a row restored in each state gives the same ledger
  transactions; a waiting `PAY` credits the receiver

### 7a. The module for retries

- **Adds:** module `retries` with the [retry rule](decisions.md#retries): the listener, one retry topic for each delay, and the
  limit. An app gives it a `RequestHandler` with its delays, as it gives a `Job` to the `jobs` module. Without one, there is no listener
- **Uses** the retry topics of Spring Kafka. The wait of 30 seconds, times 6 for the next, gives the 3 minutes. No topic for failed messages is made, because the row still
  waits and manual confirm finds it. The last failure is counted
- **Topics:** the main topic and each retry topic get 3 copies and `min.insync.replicas=2`, from settings. A test and a local
  run use 1. A deployment makes the topics before Debezium starts, so the broker does not make them with its own defaults
- **A new consumer starts at the oldest message,** `auto.offset.reset=earliest`. The default would skip what arrived before it
- **Build:** `settings.gradle`, `architecture/build.gradle` and `gradle/coverage.gradle`, and its `config` package counts for
  coverage, as in `jobs` and `metrics`. `@KafkaListener` counts as an event consumer, as `@EventListener` does today. The version catalog, lock files and checksums get Spring Kafka
- **Tests**, with Kafka in a container: a message twice, each delay, no fourth try, a failure after the last try, and the start of an app with and without a handler. They have a
  Gradle task of their own that runs in CI

### 7b. The app that carries out waiting requests

- **Adds:** app `transfer-consumer`, whose only handler calls `TransferService.carryOut(id)`, with a database user, a `PermissionsSpec`, and its lines in the build and in `README.md`. Until 13b it moves the
  money itself, so its user may also change `balances` and add to the ledger tables
- **Statements:** read the transfer. If it waits: lock it, lock the balances, update them, insert the transactions and
  entries, update the transfer. The new state is built from the row that was read under the lock, because a bank event can have changed it since
- **Too little money** is an answer of `LedgerService` and no exception, because the transfer is then saved as `REJECTED` with `AM04` in the same transaction
- **Age:** the consumer leaves a first request younger than 5 seconds to the call of the customer that made it. `carryOut` gets the age that a first request must have. The consumer passes 5 seconds, a setting, and `create` in 9 passes none.
  A later request, such as `DELIVER`, is carried out at once
- **Metrics:** the scheduler reports `transfer.requests.oldest.age`, and the consumer `transfer.requests.exhausted` and `transfer.requests.duration`. For the last, `TransferService.carryOut` returns the
  request that got its final answer, and since when it waited. So `TransferServiceImpl` needs no sixth dependency
- **Tests:** a request already done; a first request younger and older than 5 seconds; a new `DELIVER`, which is carried out at once; too little money; a `RETURNED` that arrives while `DELIVER` is carried out; two consumers with the same message

### 8a. The publication

- **Migration `V21`:** a publication with only `id` and `waiting_for`. The user of the migrations needs `CREATE` on the database for it, which `README.md` says
- **Tests:** the publication has the two columns and no other; `UpgradeSpec` and each app that a test starts have a database of their own, because the name of a publication counts for the whole database

### 8b. Debezium

- **Adds:** the settings of Debezium Server: `column.include.list`, `snapshot.mode=no_data`, no automatic publication, `ExtractNewRecordState`, so that a message has only the
  two columns. Its position is only in its slot (`MemoryOffsetBackingStore`), so it needs no disk, and no file can say something else than the slot. Rows without a request are sent too, and the consumer skips them
- **Its slot must not fill the disk.** The ledger is on the same server, so a full disk stops every payment. `max_slot_wal_keep_size` limits what the slot keeps, but PostgreSQL applies it only at a checkpoint.
  So the disk needs room for the limit and for the log of several checkpoints more. `README.md` says how much, and names the signal to act on before that: `safe_wal_size` of the slot below half of the limit. When Debezium is
  down for longer than that, the slot is lost, and Debezium ends with an error that says so. Someone removes the slot, and Debezium makes a new one. The job of manual confirm sends what was missed again
- **A quiet database next to a busy one** also makes the slot keep the log. With `lsn.flush.mode=connector_and_driver` the driver of
  PostgreSQL moves the slot on while no transfer changes. It needs a heartbeat, so a topic for it is made by hand. A test shows that the slot moves on with this setting, and stays behind without it
- **After a standby takes over** the slot must be there too: `slot.failover=true` for Debezium. The standby needs `sync_replication_slots`, `hot_standby_feedback`,
  `primary_slot_name` with a physical slot on the main server, and a database name in `primary_conninfo`. The main server names that physical slot in `synchronized_standby_slots`, so Debezium waits while that standby is down, and its slot then keeps log up to the limit. Before a planned takeover, `README.md` has
  the query that shows whether the slot is ready. If it is not, the slot is made again, and the job of manual confirm sends what was missed
- **Its image** is the official one without the connectors and libraries for other systems that have known vulnerabilities
- **CI:** a job with PostgreSQL set to `wal_level=logical`, Kafka and Debezium that repeats the four cases of the
  [probe](dependencies.md#probe), and carries one waiting request from the row to the ledger. Its images are fixed by digest and have a limit on their memory, and the daily security scan checks the one of Debezium
- **To run it:** Debezium's user needs `REPLICATION` and may read the two columns. That right would also allow a copy of the whole server, and reading the log of the other databases, so `pg_hba.conf` refuses it both. The process is restarted when it exits.
  `README.md` says how to replace a lost slot
- **Tests:** a slot that is lost and made again; a slot that moves on while only the other database is busy; a slot that is ready on a standby, and is used after the standby takes over

### 9. New transfers

- **Before it is deployed:** every app has 6, the consumer runs, and Debezium's slot is there. A row that waits before the slot exists is never sent
- **Changes:** `TransferServiceImpl.create`. First transaction: lock the quote, find its transfer, insert it as waiting.
  Second: `carryOut`
- **When the second transaction fails,** the customer gets the error as today. The transfer is saved, so the consumer carries it out, and the same quote again returns it
- **Tests:** a crash between the two transactions, refused with `AM04`, the same quote after a refusal, 20 at once, of which some may see `PENDING` while the first is carried out. The
  tests of `TASK.md` line 61 change to the new rule
- **Removed:** sending a quote again after `422`, see [decisions.md](decisions.md#what-changes-for-the-api)

### 10. Bank events

- **Changes:** `BankEventServiceImpl.receive` saves the event and the request. What happens
  while a request waits is in [decisions.md](decisions.md#a-bank-event-while-a-request-waits)
- **Too early:** an event before the first request is recorded gets an exception of its own, with a `WARN`. The one of today says that the event can never apply, which is wrong here
- **Tests:** each order of events, each event with each waiting request, a repeat of an event, the reason while `RETURN` waits. The 12 test classes that send a bank event expect the new status at once.
  They carry out the waiting request with one helper

### 11. Scheduled transfers

- **Changes:** `TransferServiceImpl.sendScheduled` saves the rate and the request. `findDueIds` skips waiting rows
- **`RETURN` keeps the price of the quote.** A rate of today would show a wrong price on a transfer that was cancelled, and an amount that rounds to zero could never be saved
- **A transfer that a bank pays** gets no request. Until 13b the scheduler holds the received amount for it in the same transaction, as today. Without that, `SETTLED` would point to a hold that is not there
- **Tests:** a rate that changes between two tries; two instances of the scheduler; a rate below the limit; a rate that makes the amount zero; a new price for a transfer that a bank pays, and then `SETTLED`

### 12a. Client of the ledger service

- **Adds:** module `ledger-client` with `LedgerClient`, in the package `com.example.ledgerclient`, with a run of its own of the architecture rules. An app that calls the ledger imports it by name. So `exchange-rates`,
  which also starts what is in the shared folders `clients` and `config`, does not find it
- **`exchange-rates` starts only what it uses.** Today it starts every service of `core`. From 13b on those of transfers, quotes and accounts need the ledger, so it would need its address too. It names the
  packages for exchange rates, the database, the caches and the jobs instead
- **Channels:** one to the writer and one to the reader. The first knows all instances of `ledger-service` from a setting, uses `round_robin`, and asks each for the health of `ledger.v1.Ledger`,
  so calls go only to the writer. It has a deadline per call from a setting (200 ms), retries off
- **Answers:** recorded, refused, error, or no answer. An outcome that it does not know is no answer, and a refusal without a known reason is an error. It turns a transfer and its request into
  one of the four requests
- **A writer whose machine is gone:** the connection stays open, and calls to it get no answer. So the client sends a keepalive ping after 10 seconds
  without data, and gives the connection up after 2 more. gRPC has this off by default. The server allows a ping every 5 seconds, because
  its default of 5 minutes would make it close the connection. This changes the settings of `ledger-service` and `ledger-reader` too
- **A name that the ledger refuses** never gets that far: the API of a quote refuses a name, bank or account number that is blank by the rule of the ledger, also one of other spaces of Unicode
- **Tests**, with a ledger inside the test: two instances, of which the writer changes, after which calls are answered again within 2 seconds; a writer
  that goes silent with its connection open; a connection with only the health
  watch on it, which stays open for 5 pings; `exchange-rates` starts without a service for transfers and without an address of the ledger, with `ledger-client` on its classpath; too slow, down, answered after the deadline, an error, an outcome from a newer version

### 12b. Circuit breaker

- **Adds:** a [circuit breaker](decisions.md#circuit-breaker) from `resilience4j-circuitbreaker` 2.4.0,
  without its Spring starter, before each call, with one for the writer, one for the reader, and one for reads with the posted balance, so that a slow one does not stop the quotes. It sends `ledger.calls` and
  `ledger.breaker.open`, and writes one line when a breaker opens or closes
- **The breaker of the writer** waits 1 second when it is open, and those of the reader 10
- **Tests:** the breaker opens, tests with 3 calls and closes; a refusal does not open it; an open breaker of the reader does not stop a payment, and that of the posted balance does not stop a quote

### 13a. Run the ledger in the tests of the transfer apps

- **Adds:** a test fixture of `ledger-service` and `ledger-reader` that starts both, each in a process of its own, because all apps have settings of the same file name. It uses the PostgreSQL of 22a,
  makes the accounts and balances of the test customers, and checks after each test that all books agree
- **Tests:** a payment through the client of 12a, from the call to the entry

### 13b. Switch

- **Stop and start.** `transfer-service`, `scheduler` and `transfer-consumer` all move money. An old one next to a new one would book one payment in both ledgers. So all three stop before the first new one starts
- **Starts empty:** no balance or entry is copied, because nothing is deployed. An environment that has transfers needs a
  copy of both first, which is not part of this plan
- **Changes:** `TransferServiceImpl` uses `LedgerClient` in place of `AccountBalanceService` and `LedgerService`, so it goes
  from 5 to 4 dependencies. `AccountServiceImpl` reads both balances from the ledger, and all pages of the entries, and `QuoteServiceImpl` the currencies, without the posted balance. `TASK.md` and `NOTES.md` say that the entries add up to the available balance. The answers change as
  [decisions.md](decisions.md#what-changes-for-the-api) says. Without an answer of the ledger they give `503`
- **Statements of a request:** read the transfer; call; lock the transfer, and save the answer if it still waits for that
  request. The new state is built from the row that was read under the lock, so a `RETURNED` that arrived during the call stays. No transaction is open during a call
- **Removed** from `core`: the services and repositories of the ledger and the account balances, with their tests, because the build refuses a public method that nothing calls
- **Rights:** no app of the transfer side may use `balances` or the old ledger tables any more
- **Tests:** the 18 classes that need a ledger use the fixture of 13a. After each test, both sides must agree. Also no answer,
  a late answer, an error, a `RETURNED` during the call for `DELIVER`, and an account with 501 entries, which are all in the answer

### 13c. Remove the old ledger types

- **Removed** from `core`: `TransferMovement`, `TransferOutcome` and their tests
- **Removed** from `ledger-model`: `LedgerTransaction`, `LedgerEntry`, `LedgerTransactionKind`, `AccountBalance` and `UnbalancedLedgerException`. `ledger-service` does not use them
- **Tests:** the existing ones

### 14. Manual confirm

- **Adds:** to `retries`, the job that asks: how often, and the limit of each request. It runs through the existing `jobs` module. `scheduler`
  gives it a handler that calls `TransferService.confirmWaiting`. Without one, there is no job. So `scheduler` does not
  listen to Kafka, and `transfer-consumer` does not ask. For the call, `LedgerClient` gets `confirm`, with its
  own deadline of 5 seconds and no circuit breaker. `withoutRedis` is `RUN`
- **It remembers which request it asked about,** and saves the answer only if the transfer still waits for that one. The answer names only the transfer. So without this check, "recorded" for `DELIVER` could count for a `RETURN` that waits since
- **One request without an answer** does not end the run. Only a call that fails does
- **Saving the row again** also happens under the lock, and only while the transfer still waits for the same request
- **Metrics:** `transfer.requests.overdue`, read from the database at each export, and `transfer.requests.duration` for the requests that the job settles
- **`JobsConfig`** accepts an app without a job. Today such an app does not start, and `transfer-consumer` would be one
- **Threads:** the scheduler gets two, so that a long run does not hold up scheduled payments
- **Changes:** the consumer skips a first request older than 15 minutes
- **Statements:** read the requests that have waited for more than 5 minutes, 100 at a time by id; call; for each answer
  lock the transfer, and save it if it still waits for that request. No transaction is open during the call. The count of the requests past
  their limit comes first
- **Tests:** each row of [manual confirm](decisions.md#manual-confirm); a missing first request just under and
  just over 15 minutes; the limit of each request; a late first request after the close; the job and the consumer
  at the same moment, also when the consumer moves the transfer on to its next request; the ledger down; one request without an answer among 100; the start of both apps; more than 100 rows; a full call slower than 200 ms; a request long past its limit is still asked for; a lost message; a first request
  that the job closes in time is never reported to a person; a second instance that does not run the job reports the same number

### 15. Old tables

- **Migration:** drop `ledger_entries`, `ledger_transactions`, `balances`
- **Order of deployment:** only when no app from before 13b runs
- **Tests:** `UpgradeSpec`, which reads `ledger_entries` today

### 16. Limits of the database users

- **Who does it:** the administrator, outside this repository. `README.md` lists the commands, and `PermissionsSpec` runs the same ones and tests them. No migration and no app gives a right.
  A migration could not: the functions belong to the superuser, and PostgreSQL only warns when someone else takes a right on them away
- **The lock of the writer:** by default PostgreSQL lets every user take advisory locks, also one that can only read. In the database of the ledger, only
  `ledger-service` and the migrations keep that right, because Flyway takes one too. All others lose it with `REVOKE EXECUTE` from `PUBLIC` on every function of advisory locks. The two grants
  are in the same transaction as the `REVOKE`, or the next save of the writer fails. So neither the reader nor Debezium can stop the writer
- **Who may connect:** only the users of the ledger to its database, and only the users of the transfer side to theirs. By default every user may connect to both
- **Connections:** every user has a limit, a setting, and a test checks that they add up to less than `max_connections` less the 3 that PostgreSQL keeps. That of the writer
  has room for two instances, a rollout, and a connection that is still waiting for the standby. That of the reader is 50, which is enough for 10 instances. More instances need a higher one, or the new instance is refused.
  The apps of the transfer side get a pool size as a setting, because the default of 10 for each instance would not fit
- **Tests:** each user except the two is refused a lock; the writer and Flyway still get one; a user of the other database is refused; when the reader has all its connections, the writer still gets one

The rights at the end. Those of `ledger-service` and of today's transfer apps are tested already.

| User | Read | Write |
|---|---|---|
| `transfer-service` | users, accounts, quotes, transfers, bank events, exchange rates | insert quotes, transfers, bank events; update the state of transfers; update one column of quotes, only because the lock needs it |
| `scheduler` | quotes, transfers, exchange rates | update the state of transfers, and the same column of quotes |
| `transfer-consumer` | quotes, transfers | update the state of transfers, and the same column of quotes |
| `exchange-rates` | exchange rates | insert exchange rates |
| `ledger-service` | the five tables of its database, and not the history of Flyway | insert transactions, entries, refusals; open an account outside, with the sequence of their numbers; update the amount of a balance |
| `ledger-reader` | accounts, balances, transactions and entries of the ledger | none |
| Debezium | two columns of transfers | none |
| `migrations` | all | owns the tables |

### 27. In progress

- **Before it is deployed:** its migration has run. An instance of the version before cannot read an `IN_PROGRESS` transfer, so its requests for one fail until it is replaced
- **Changes:** `BankTransfer.InProgress` with the status `IN_PROGRESS` takes the place of `Pending`. `FirstRequest` is `PENDING`. `TransferResponse` shows `PENDING` as `IN_PROGRESS`.
  `WaitingTransfer` gets `recordedLate`, and `saveAnswer` gets the moment before which a request is late, the same as `confirm`
- **Migration:** the checks on the request and the route know the new status. The table is written again under a lock, so it gives up after 3 seconds of waiting for that
- **What it means for customers** is in [decisions.md](decisions.md#what-changes-for-the-api)
- **Tests:** each waiting request that is recorded in time and too late; exactly 15 minutes; money that is given back once when it is asked twice; a payment to one of our accounts that is found late; a row of the
  version before; what the customer sees without an answer. The test of 9 with 20 requests at once then sees `IN_PROGRESS`

## After this plan: the account service

Who a customer is does not belong to a transfer. Once the ledger is split off, customers get a service of their own. It has
its own plan, and no pull request above depends on it.

| Service | Owns |
|---|---|
| Account service | the customer: name, address, bank, and which accounts they have |
| Ledger service | the money: accounts by id and currency, balances and entries |
| Transfer service | the transfer: quote, state and requests. It keeps only account ids |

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

For 24 to 16, two searches of `main` at `84024eb` were compared, one for each step and one without knowing the plan. They agree on the 21 files of `core` and `transfer-service` that
use the ledger or a balance, the 4 places that open a transaction, the 30 log lines, and the one call of the contract that is built, `Record`. `core` has classes of the same names as `ledger-service`. They stay as they are until 13c.

| What | Where | What happens to it |
|---|---|---|
| Ledger and balance services and repositories | 8 files in `core` | removed in 13b |
| Ledger and balance types | 7 files in `core` | shared ones move in 1. `TransferMovement` goes in 13c, `PostedEntry` stays |
| Transfer states and service | 6 files in `core` | changed in 6, 9, 11 and 13b |
| Account API | 3 files in `transfer-service` | changed in 13b |
| One transaction for transfer and money | create, scheduled send, bank event | split in 9, 10 and 11 |
| Foreign keys from the ledger to `transfers` and `accounts` | `V3` lines 11 and 21, `V11` line 7, `V16` line 26 | gone in 15. The ledger has its own to its accounts |
| Tests that need the ledger | 18 classes: the 15 that extend `ApiSpecification`, `RestartSpec`, `SchedulerApplicationSpec`, and the `PermissionsSpec` of `scheduler` | changed in 13b |

**Reused:** `TransferMovement` until 13c, `Database`, `metrics`, the ISO reason codes, the test fixtures. `jobs` runs the job
of manual confirm. It works on a timer, so it does not fit a consumer.

## Security check

| Connection or data | Now | Before a deployment |
|---|---|---|
| Apps to the ledger | plain gRPC on a private port | mutual TLS, and only our apps may call |
| A send of the ledger to PostgreSQL that hangs | Linux gives up after about 15 minutes, `tcp_retries2=15`. Until then the stuck instance still says that it is the writer | `net.ipv4.tcp_retries2=5` for the container of the ledger, which was 14 seconds in a test with a network that was cut |
| Apps and Debezium to PostgreSQL | as today | TLS with a checked certificate. Debezium's default, `prefer`, falls back to plain text |
| Apps and Debezium to Kafka | plain, for tests only | TLS and a user per app |
| Passwords | environment variables, none in the repository | the same, or a token of AWS IAM for each login of the ledger |
| Message to Kafka | only an id and a request | the same |
| Call to the ledger | account ids and amounts. A `send` to someone outside also has their name, bank and account number | the same, and only over mutual TLS, as above |
| The lock of the writer | only the user of `ledger-service` can save, so an app with another user cannot. No other user is made for this database yet | the same, no other app can take the lock, see [16](#16-limits-of-the-database-users), and no pooler such as PgBouncer between them |
| Input of the ledger | required fields, currency and decimals are checked where the call arrives | the same |
| New libraries and images | fixed versions and checksums, and the daily scan. The images of Debezium and Kafka join it in 8b | the same |
| Debezium's user | `REPLICATION`, which can also copy the whole server and read the log of each database | `pg_hba.conf` lets it into the transfer database only. There it can read every change, so its password is kept like the one of the owner |

## Audit of this plan

| Checked against | Result |
|---|---|
| Two searches of the code | PASS, see above |
| Rules of the build: layers, 5 dependencies, 200 lines, one repository per service, no unused methods | PASS. Two lists get stricter, in 3 and 7a. None is loosened |
| Published docs of each dependency | PASS. What the docs do not say was tested |
| Industry practice | PASS. Two departures, with their reasons, in [ADR 0001](adr/0001-split-the-ledger.md) and [ADR 0002](adr/0002-one-writer.md) |
| Security | PASS for local use. The gaps before a deployment are listed above |
| Each requirement has a pull request | PASS |
| 17 to 21 against a test version of the writer | PASS, see [ADR 0002](adr/0002-one-writer.md). Not tested: a deployment, separate machines, and what [23b](#23b-test-a-lost-database) adds: a writer that finds a new main database, reads during payments, and bank payments under load |
| The steps that are not built, against the code at `84024eb` | Five audits: the ledger, the transfer side, Kafka and the users of the database, a search that did not know the plan, and what was decided before. All findings are in this text |
| A separate reviewer, against the code | Six rounds, 24 findings, all fixed in this text |
