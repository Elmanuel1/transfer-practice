# Plan: the bank proxy, and cancelling a transfer

9 pull requests. Each keeps the build green, and can be released in this order. The code that they start from is `main` at `e0bc513`.

## Order

1. **1** lets a customer cancel a scheduled transfer. It needs no proxy, and can be released alone.
2. **2 to 5** build the proxy, with a fictional bank. Nothing calls it yet.
3. **6 and 7** get the transfer side ready. Everything that gives a payment to the proxy, saves a result, asks for a lost one or cancels at the bank is there before the first payment waits for a bank.
4. **8** is the switch: from then on a payment reaches a bank. The old endpoints for banks leave in the same pull request, so nothing without a signature can decide a payment of the proxy.
   It is small, so that it can be undone alone.
5. **9** drops the old table, and tests the whole path with more faults.

- **8 is for an environment without transfers.** Nothing is deployed, so no payment is open at an old endpoint, and none can come back there. This is the same rule as for the switch to the ledger.
- **Migrations and apps are deployed apart,** also when they come in one pull request. One that adds something goes before the app that uses it. One that removes something goes after the last app that uses it.
- **Apps that read a new value go before apps that save it.** So every app of 7 runs before the first one of 8.
- **Each pull request that changes the API** also changes `TASK.md` and the other documents.

## Pull requests

Points are an estimate of the size. Each part of a pull request is a commit of its own.

| # | What it does | Points | Requirements |
|---|---|---|---|
| 1 | Let a customer cancel a scheduled transfer | 8 | C1 to C5, C15, C20, C21, C23 |
| 2 | Add the library of the proxy: accept and save a payment | 9 | B19, B20, B37, B46, and B29 for `PENDING` |
| 3 | Send a payment to a fictional bank, ask for the status, and send again | 10 | B2 to B5, B7 to B9, B16 to B18, B22 to B24, B29, B33, B36, B38 to B40 |
| 4 | Take the messages, returns and cancellations of a bank | 11 | B2 for a request, B6, B15, B21, B25 to B28, B33 for a cancellation, B34, B35, B41, B47 to B49, and C7 to C13, C16, C17, C18, C22, C24 to C27 at the proxy |
| 5 | Make the proxy ready to run: breaker, metrics, logs, Debezium and the fault test | 9 | B12, B44, B45, B49 for the breaker and the metric |
| 6 | Get the transfer side ready to wait for a bank | 10 | none, not used yet |
| 7 | Let the consumer and the job talk to the proxy | 10 | B1, B10, B11, B13, B14, B30 to B32, B42, B43, and C6, C9, C14 to C16, C19, C22, C24 |
| 8 | Switch: let payments wait for a bank, and remove the endpoints for bank events | 4 | B1 and B11 from end to end. See [what leaves](#what-leaves) |
| 9 | Drop the table of bank events, and test with more faults and load | 5 | the service levels, and all of the above under load |

## What each one changes

### 1. A customer cancels a scheduled transfer

- `V24` adds `transfers.cancellation`, empty, `REQUESTED` or `REJECTED`. `CANCELLED` is allowed for both routes, as now. Each app that updates `transfers` gets the right to update the column.
- `TransferServiceImpl` has 185 of 200 lines. `WaitingTransferService` and `WaitingTransferRepository` take `confirm`, `findWaiting`, `countWaiting` and `findOldestWaitingSince`. Answers are still saved by `TransferService`.
- `CancellationRequestController` in `apis.cancellationrequest` calls `TransferService.cancel`, so it needs no repository of its own. `ScheduledTransfer.cancel` becomes a move to `WaitingTransfer.Return`.
  `FirstRequest.Send` keeps the wish, and both `recorded` and `recordedLate` then give `Return`. `ReasonCodeCatalog` shows `CUST` for a `CANCELLED` transfer with a cancellation, and `RATE_CHANGED` otherwise.
  Until 8, nothing can stop a payment that is at the bank, so its `cancellation` is `REJECTED` at once.
- **Statements for a cancellation:** 1 `SELECT ... FOR UPDATE` of the transfer and its quote, 1 `UPDATE` of the transfer. A repeat has only the first.
- **Tests:** each status, twice at the same moment, at the same moment as the payment date, before the ledger has answered, with an answer that comes late, for both routes, and that the books agree after each.

### 2. The library accepts and saves payments

- Module `circuit-breaker`, from `LedgerClientConfig` lines 45 to 80 and the call wrapper of `CircuitBreakerLedgerClient`. The metric and its name stay.
- Module `bank-api`, with the service `BankPayments`: `Send`, `Find` for up to 100 ids, `Cancel`, `RequestCancellation`, `FindReturns`, `ConfirmReturn`. The answers have the state of the cancellation. The two calls that cancel work from 4 on, and nothing calls them before 7.
- `flyway/bank`, with the four tables, and checks that a status fits the other columns. `payments` has a partial index on the time of the next step.
  The test of its migrations joins the matrix in `build.yml` and `security-scan.yml`.
- Module `bank-proxy` in the package `com.example.bankproxy`, with a test app. The types `Payment.*`, `LockedPayment`, the ids and the secret types. The app sets `synchronous_commit` for its connections.
  Each new module joins `architecture/build.gradle` in the pull request that adds it, with a run of the rules for its base package.
  Two rules of the build for this module: no `default` in a `switch` over a sealed type, and no use of a class of an app. **Statements for `Send`:** 1 `INSERT ... ON CONFLICT DO NOTHING`. Only for a repeat, 1 `SELECT` and 1 message to the log of PostgreSQL, so that the commit waits for the standby. `Find` has the same two.

### 3. A payment goes to the bank, and a lost one again

- `fictional-bank` is a test fixture, on the HTTP server of the JDK. It can be slow, answer nothing, stop in the middle of an answer, fail, answer twice, say "not found" wrongly, and report later. It counts the payments for each id.
- `Committed<T>` in the module `database`, `SavedSend`, `BankTranslator`, the app `fictional-bank-proxy` that imports the library, the HTTP client, the worker, the claim, and the check of the times when the app starts.
  **Statements for a send:** 1 `SELECT ... FOR UPDATE SKIP LOCKED`, 1 `UPDATE` with the claim and the send, commit, the call, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE` with the answer.
- `StatusCheck`, `sendAgain`, `notPaid` and the times of the next step. The statements are those of a send.
- **Tests:** the app is killed before the send is saved, after it, and after the call. Two instances run at once. An old status check arrives late. After each, the fictional bank has at most one payment for each id.

### 4. The messages, returns and cancellations of a bank

- `POST /bank-messages`, on a port of its own, apart from gRPC. The translator checks the signature over the raw body. **Statements:** 1 `INSERT` into `bank_messages`, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE`.
- `returns`, `FindReturns` and `ConfirmReturn`. A return also changes a time on `payments`, so that its message is sent.
  **Tests:** a return before "paid", after it, twice, and for a payment whose money went back already.
- `CancellationRequest.Pending`, `Accepted` and `Rejected`, and `ConfirmedCancellation`. **Statements to save a request:** 1 `SELECT ... FOR UPDATE` of the payment, 1 `INSERT` of the request, and 1 `UPDATE` of the payment, whose next step becomes "ask for the status", due now. So a worker sees the stop on the row that it locks. An unknown id is an `INSERT` into both tables. **With the answer:** 1 `UPDATE` of each.
  **Tests:** for a payment that was never sent, and for an unknown id: the bank does not have it, has it, and does not answer until later. Only the first gives the money back. A `Send` that comes after such a request sends nothing. When the bank had it, and says "not found" 3 minutes later, it gets no payment from us, for a known and for an unknown id. The job cancels, the bank has it, and the customer cancels: one `camt.056` goes out. `Cancel` and `RequestCancellation` in both orders, and again after 5 minutes: one request, with its first times. A payment that becomes paid, and one that fails, while the request is saved and not sent. A request goes out within a second when no call is open. `NOOR` for a payment that never arrives: `CANCELLED`, and never sent again. `NOOR` for one that arrives later: one new request, and after a second `NOOR` no third. The first `NOOR` again after the second message: nothing changes. A cancellation right after a second send without an answer, where the first was cancelled: the money goes back only when "failed" is trusted. The proxy restarts after `NOOR`: the payment still becomes `CANCELLED`. A payment that was processed: `RJCR`, and its result is there within 10 seconds. A cancellation and a send at the same moment, many times. A worker that stops between saving a send and calling the bank, while a customer cancels. A send that is lost, and a cancellation that the bank refuses
  for another reason than `NOOR`: the payment is sent again. No payment that the fictional bank paid has its money given back.

### 5. The proxy is ready to run

- The breaker before the send is saved. Metrics through the module `metrics`. A test reads every log line of all tests, and finds no name, account number or key.
- The settings of Debezium that are fixed today come from the environment: publication, table, columns, slot and topic. One Debezium runs for each proxy database.
  Its publication has the columns `id` and `status`. `debezium/test.sh` runs its cases for both sources.
  `message.prefix.exclude.list=.*` leaves out the small messages with which an answer waits for the standby. A new case checks that such a message is not sent, and that the next payment still is.
- `load/faults.sh` starts the proxy of `PARTNER`, its database, its Debezium and the fictional bank. `bank_events.sql` still reports on the transfers that wait for nothing, so the test passes before the switch, which removes it.

### 6. The transfer side is ready to wait for a bank

- A migration that lets `IN_PROGRESS` wait for `SEND_TO_BANK` and `RESULT`. The publication has both columns already.
- `RetriesConfig` takes one `RequestHandler` today, and `RequestListener` reads only `waiting_for`. Both take several, each with its topic and delays.
- Module `bank-client`, with one channel for each bank, the time limits and the breaker. A timeout is an answer.
- A waiting state for the bank beside `WaitingTransfer`, which stays for the ledger. `TransferRow` maps the two values. `LedgerRequest` keeps its four. `findWaiting` and `countWaiting` read only what waits for the ledger,
  so `ConfirmJob` never meets the new state. No endpoint for bank events takes it.

### 7. The consumer and the job talk to the proxy

- `BankPaymentService` and its repository, with the handler for messages of a proxy and a job in `scheduler`. The proxies are asked also while the ledger is down. The limits are 10 minutes for `SEND_TO_BANK` and 30 for `RESULT`.
  **Statements for a result:** 1 `SELECT`, the call, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE`.
- The handler of `transfer-consumer` calls the ledger or the proxy, by what the row waits for. It may read `users` and `accounts`, for the name and address of the sender. Its tests save a waiting row themselves.
  **Statements for a payment:** those of a result, and the first `SELECT` also reads the sender.
- The endpoint of 1 lets a transfer at the bank wait for the answer of the proxy. The consumer sees `cancellation` on the row, and calls the proxy.

### 8. The switch

- `FirstRequest.Send.recorded` and `ScheduledTransfer.send` lead to `SEND_TO_BANK`, and nothing else in the path changes. `load/bank_events.sql` leaves with the endpoints.
  The fault `update` pays through the version before, whose bank payments then have no way to end. So it leaves the list of faults here.

### 9. The end

- The fault `update` comes back, because the version before then uses the proxy.
- See [what leaves](#what-leaves). The migration also adds a check that an `IN_PROGRESS` transfer waits for something.
- New faults: a proxy killed, a bank that is slow, a bank that is down, a webhook that is lost, and cancellations during each. At the end: no payment twice at the bank, no payment there whose money went back,
  and the books agree.

## What leaves

| What | In | Replaced by |
|---|---|---|
| `POST /bank-events` and `POST /bank-events/north` | 8 | `POST /bank-messages` on the proxy of each bank |
| The answers `404` and `409` for a bank event | 8 | the proxy decides, and saves an answer that disagrees |
| `BankEventService`, its repository, and the types of `models.bankevent` that nothing else uses | 8 | the results of the proxy |
| The table `bank_events`, and the rights to it | 9 | `bank_messages` in each proxy database |

## Existing code

Three searches of `main` at `e0bc513`, one for each area, and a second pass with other words:

| Area | Found |
|---|---|
| Transfers and API | 7 kinds of endpoint, of which 2 leave. 20 `switch` statements, of which 12 change. 11 rules of the table, of which 2 change |
| Consumer, jobs, messages | 5 parts that the shared rules describe and that only fit the ledger: the breaker, the limits, the handler, the overdue count and the name of the job |
| Build, CI, users, tests | 9 build files, 5 workflows, and 3 test scripts that a new app or database changes |
| Second pass, with 5 other patterns | no production file that the first pass missed |

**Reused:** `Database` and `DbTransaction`, `metrics`, `jobs` for the job of `scheduler`, `retries`, the ISO reason codes, the container for migrations, `PostgresServer`, `AppProcess` and `SilentNetwork` for tests.

**Nothing to reuse:** no endpoint, table or app calls a bank, checks a signature or cancels a transfer.

## Security check

| Connection or data | In this plan | Before a deployment |
|---|---|---|
| `transfer-consumer` and `scheduler` to a proxy | plain gRPC on a private port, with a time limit | mutual TLS, and only these two may call |
| A proxy to its bank | HTTPS with a checked certificate and host name, and no redirects. Plain HTTP only to the fictional bank, on the same machine | the way that the bank asks for |
| A bank to the webhook | a signature over the raw body and its time, which may be 5 minutes away, and a limit on the size of the body | also only from the addresses of the bank |
| A proxy to its PostgreSQL, and Debezium to it | on the same machine | TLS, with the certificate and the host name checked |
| Debezium and the apps to Kafka | on the same machine, with ids and statuses only | TLS, and a login for each app |
| TLS wherever it is used | version 1.2 at least, 1.3 preferred | the same |
| Webhook and gRPC | two ports. Whoever reaches the webhook cannot call `Send` or `Cancel` | only the webhook is reachable from outside |
| Keys of a bank | environment variables of its own app | the same |
| Names, addresses and account numbers | in the proxy database, and never in Kafka, a log or a metric | encryption of the disk, and a rule for how long they are kept |
| Users of the proxy database | one for the app, one for migrations, one for Debezium. The app cannot delete or change a table | the same |
| Who may cancel | no check, as for every endpoint today | a login, and the check of the owner |

## Audit of this plan

| Checked against | Result |
|---|---|
| Rules of the build: layers, 5 dependencies, 200 lines, one repository for each service | PASS. 1 makes room in `TransferServiceImpl` before it adds to it. None is loosened, and two are added, in 2 |
| Published docs of each dependency | PASS, see [dependencies.md](dependencies.md) |
| Industry practice | PASS. One departure, with its reason, in [dependencies.md](dependencies.md#how-others-let-a-customer-cancel) |
| Security | PASS for local use. The gaps before a deployment are listed above |
| Each requirement has a pull request | PASS, checked by a script |
