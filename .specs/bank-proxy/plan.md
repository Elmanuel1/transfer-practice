# Plan: the bank proxy, and cancelling a transfer

27 pull requests. Each keeps the build green and changes one thing. The code that they start from is `main` at `e0bc513`.

## Order

1. **1 to 3** let a customer cancel a scheduled transfer. They need no proxy, and can be released alone.
2. **4 to 15** build the proxy, with a pretend bank for the tests. Nothing calls it yet.
3. **16 to 23** get the transfer side ready. Everything that gives a payment to the proxy, saves a result or asks for a lost one is there before the first payment waits for a bank.
4. **24** is the switch: from then on a payment reaches a bank. The old endpoints for banks leave in the same pull request, so nothing without a signature can decide a payment of the proxy.
5. **25** lets a customer cancel a payment that is at the bank.
6. **26 and 27** drop the old table, and test the whole path with more faults.

- **24 is for an environment without transfers.** Nothing is deployed, so no payment is open at an old endpoint, and none can come back there. This is the same rule as for the switch to the ledger.
- **Migrations and apps are deployed apart.** One that adds something goes before the app that uses it. One that removes something goes after the last app that uses it.
- **Apps that read a new value go before apps that save it.** So every app of 23 runs before the first one of 24.
- **Each pull request that changes the API** also changes `TASK.md` and the other documents.

## Pull requests

Points are an estimate, with 4 as the most for one pull request.

| # | What it does | Points | Requirements |
|---|---|---|---|
| 1 | Add the column for a cancellation | 1 | none, not used yet |
| 2 | Move the wait for the ledger out of the transfer service | 3 | none, no behaviour change |
| 3 | Let a customer cancel a scheduled transfer | 4 | C1 to C5, C15, C20, C21, C23 |
| 4 | Move the circuit breaker to a module of its own | 2 | none, no behaviour change |
| 5 | Add the contract of the proxy | 2 | none, not used yet |
| 6 | Add the tables of the proxy | 2 | none, not used yet |
| 7 | Accept and stop a payment | 4 | B19, B20, B26, B35, B37, B46, and B29 for `PENDING` |
| 8 | Add a pretend bank | 2 | none, only tests |
| 9 | Send a payment to the bank | 4 | B2, B3, B22, B23, B27, B29, B36, B38, B40 |
| 10 | Ask for the status, and send again | 4 | B4, B5, B7, B8, B9, B16, B17, B18, B24, B33, B36, B39 |
| 11 | Take the messages of a bank | 3 | B15, B21, B41, B47 |
| 12 | Save money that a bank sends back | 3 | B28, B34, B48 |
| 13 | Ask the bank to cancel | 4 | B2 for a request, B6, B25, C7 to C13, C17, C18, C22, C24 at the proxy |
| 14 | Add the breaker, the metrics and the logs of the proxy | 3 | B12, B44, B45 |
| 15 | Add the app of the second bank | 2 | B22 |
| 16 | Let a transfer wait for a bank in the database | 1 | none, not used yet |
| 17 | Let one app listen to several topics | 3 | none, no behaviour change |
| 18 | Add the client of the proxy | 3 | none, not used yet |
| 19 | Send the ids of changed payments to Kafka | 3 | none, not used yet |
| 20 | Add the transfer that waits for a bank to the model | 3 | none, not saved yet |
| 21 | Run the proxies in the fault test | 3 | none, only tests |
| 22 | Save the results of the proxy, and ask for lost ones | 4 | B10, B11, B13, B14, B30, B31, B32, B42, B43 |
| 23 | Let the consumer give a payment to the proxy | 3 | B1 |
| 24 | Let payments wait for a bank, and remove the endpoints for bank events | 4 | B1 and B11 from end to end. See [what leaves](#what-leaves) |
| 25 | Let a customer cancel a payment at the bank | 3 | C6, C9, C14, C15, C16, C19, C22, C24 |
| 26 | Drop the table of bank events | 1 | none |
| 27 | Test the path to the bank with more faults and load | 4 | the service levels, and all of the above under load |

## What each one changes

### 1 to 3. Cancel a scheduled transfer

- **1:** `V24` adds `transfers.cancellation`, empty, `REQUESTED` or `REJECTED`. `CANCELLED` is allowed for both routes, as now. Each app that updates `transfers` gets the right to update the column.
- **2:** `TransferServiceImpl` has 185 of 200 lines. `WaitingTransferService` and `WaitingTransferRepository` take `confirm`, `findWaiting`, `countWaiting` and `findOldestWaitingSince`. Answers are still saved by `TransferService`.
- **3:** `CancellationRequestController` in `apis.cancellationrequest` calls `TransferService.cancel`, so it needs no repository of its own. `ScheduledTransfer.cancel` becomes a move to `WaitingTransfer.Return`.
  `FirstRequest.Send` keeps the wish, and both `recorded` and `recordedLate` then give `Return`. `ReasonCodes` shows `CUST` for a `CANCELLED` transfer with a cancellation, and `RATE_CHANGED` otherwise.
  Until 25, nothing can stop a payment that is at the bank, so its `cancellation` is `REJECTED` at once.
- **Statements for a cancellation:** 1 `SELECT ... FOR UPDATE` of the transfer and its quote, 1 `UPDATE` of the transfer. A repeat has only the first.
- **Tests:** each status, twice at the same moment, at the same moment as the payment date, before the ledger has answered, with an answer that comes late, for both routes, and that the books agree after each.

### 4 to 6. The base

- **4:** module `circuit-breaker`, from `LedgerClientConfig` lines 45 to 80 and the call wrapper of `CircuitBreakerLedgerClient`. The metric and its name stay.
- **5:** module `bank-api`, with the service `BankPayments`: `Send`, `Find` for up to 100 ids, `Cancel`, `RequestCancellation`, `FindReturns`, `ConfirmReturn`. The answers have the state of the cancellation.
- **6:** `flyway/bank`, with the four tables, and checks that a status fits the other columns. `payments` has a partial index on the time of the next step.
  The test of its migrations joins the matrix in `build.yml` and `security-scan.yml`.

### 7 to 10. A payment, from the contract to the bank

- **7:** module `bank-proxy` in the package `com.example.bankproxy`, and the app `bank-partner`. The types `Payment.*`, `LockedPayment`, the ids and the secret types. The app sets `synchronous_commit` for its connections.
  Each new module joins `architecture/build.gradle` in the pull request that adds it, with a run of the rules for its base package.
  A rule of the build for this module refuses `default` in a `switch` over a sealed type. **Statements for `Send`:** 1 `INSERT ... ON CONFLICT DO NOTHING`, and 1 `SELECT` only for a repeat.
- **8:** test fixture `pretend-bank`, on the HTTP server of the JDK. It can be slow, answer nothing, stop in the middle of an answer, fail, answer twice, say "not found" wrongly, and report later. It counts the payments for each id.
- **9:** `Committed<T>` in the module `database`, `SavedSend`, `BankTranslator`, the HTTP client, the worker, the claim, and the check of the times when the app starts.
  **Statements for a send:** 1 `SELECT ... FOR UPDATE SKIP LOCKED`, 1 `UPDATE` with the claim and the send, commit, the call, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE` with the answer.
- **10:** `StatusCheck`, `sendAgain`, `notPaid` and the times of the next step. The statements are those of 9.
- **Tests of 9 and 10:** the app is killed before the send is saved, after it, and after the call. Two instances run at once. An old status check arrives late. After each, the pretend bank has at most one payment for each id.

### 11 to 15. The rest of the proxy

- **11:** `POST /bank-messages`, on a port of its own, apart from gRPC. The translator checks the signature over the raw body. **Statements:** 1 `INSERT` into `bank_messages`, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE`.
- **12:** `returns`, `FindReturns` and `ConfirmReturn`. A return also changes a time on `payments`, so that its message is sent.
  **Tests:** a return before "paid", after it, twice, and for a payment whose money went back already.
- **13:** `CancellationRequest.Pending`, `Accepted` and `Rejected`, and `ConfirmedCancellation`. **Statements:** 1 `SELECT ... FOR UPDATE` of the payment, 1 `INSERT`, and 1 `UPDATE` of each with the answer.
  **Tests:** a cancellation and a send at the same moment, many times. A worker that stops between saving a send and calling the bank, while a customer cancels. A send that is lost, and a cancellation that the bank refuses:
  the payment is sent again. No payment that the pretend bank paid has its money given back.
- **14:** the breaker before the send is saved. Metrics through the module `metrics`. A test reads every log line of all tests, and finds no name, account number or key.
- **15:** `bank-north`, with the format of `NorthBankEventRequest`. It runs the tests of the library.

### 16 to 22. The transfer side gets ready

- **16:** a migration that lets `IN_PROGRESS` wait for `SEND_TO_BANK` and `RESULT`. The publication has both columns already.
- **17:** `RetriesConfig` takes one `RequestHandler` today, and `RequestListener` reads only `waiting_for`. Both take several, each with its topic and delays.
- **18:** module `bank-client`, with one channel for each bank, the time limits and the breaker. A timeout is an answer.
- **19:** the settings of Debezium that are fixed today come from the environment: publication, table, columns, slot and topic. One Debezium runs for each proxy database.
  Its publication has the columns `id` and `status`. `debezium/test.sh` runs its cases for both sources.
- **20:** a waiting state for the bank beside `WaitingTransfer`, which stays for the ledger. `TransferRow` maps the two values. `LedgerRequest` keeps its four. `findWaiting` and `countWaiting` read only what waits for the ledger,
  so `ConfirmJob` never meets the new state. No endpoint for bank events takes it.
- **21:** `load/faults.sh` starts the two proxies, their databases, their Debezium and the pretend bank. `bank_events.sql` still reports on the transfers that wait for nothing, so the test passes before the switch. 24 removes it.
- **22:** `BankPaymentService` and its repository, with the handler for messages of a proxy and a job in `scheduler`. The proxies are asked also while the ledger is down. The limits are 10 minutes for `SEND_TO_BANK` and 30 for `RESULT`.
  **Statements for a result:** 1 `SELECT`, the call, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE`.

### 23 to 25. The switch

- **23:** the handler of `transfer-consumer` calls the ledger or the proxy, by what the row waits for. It may read `users` and `accounts`, for the name and address of the sender. Its tests save a waiting row themselves.
  **Statements for a payment:** those of a result in 22, and the first `SELECT` also reads the sender.
- **24:** `FirstRequest.Send.recorded` and `ScheduledTransfer.send` lead to `SEND_TO_BANK`, and nothing else in the path changes. `load/bank_events.sql` leaves with the endpoints.
  The fault `update` pays through the version before, whose bank payments then have no way to end. So it leaves the list of faults here.
- **25:** the endpoint of 3 lets a transfer at the bank wait for the answer of the proxy. The consumer sees `cancellation` on the row, and calls the proxy.
  The fault `update` comes back, because the version before is then 24.

### 26 and 27. The end

- **26:** see [what leaves](#what-leaves). It also adds a check that an `IN_PROGRESS` transfer waits for something.
- **27:** new faults: a proxy killed, a bank that is slow, a bank that is down, a webhook that is lost, and cancellations during each. At the end: no payment twice at the bank, no payment there whose money went back,
  and the books agree.

## What leaves

| What | In | Replaced by |
|---|---|---|
| `POST /bank-events` and `POST /bank-events/north` | 24 | `POST /bank-messages` on the proxy of each bank |
| The answers `404` and `409` for a bank event | 24 | the proxy decides, and saves an answer that disagrees |
| `BankEventService`, its repository, and the types of `models.bankevent` that nothing else uses | 24 | the results of the proxy |
| The table `bank_events`, and the rights to it | 26 | `bank_messages` in each proxy database |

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
| A proxy to its bank | HTTPS with a checked certificate and host name, and no redirects. Plain HTTP only to the pretend bank, on the same machine | the way that the bank asks for |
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
| Rules of the build: layers, 5 dependencies, 200 lines, one repository for each service | PASS. 2 makes room in `TransferServiceImpl` before 3 adds to it. None is loosened, and one is added in 7 |
| Published docs of each dependency | PASS, see [dependencies.md](dependencies.md) |
| Industry practice | PASS. One departure, with its reason, in [dependencies.md](dependencies.md#how-others-let-a-customer-cancel) |
| Security | PASS for local use. The gaps before a deployment are listed above |
| Each requirement has a pull request | PASS, checked by a script |
