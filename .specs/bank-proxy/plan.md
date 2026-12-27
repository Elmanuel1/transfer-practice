# Plan: the bank proxy, and cancelling a transfer

25 pull requests. Each keeps the build green and changes one thing. The code that they start from is `main` at `e0bc513`.

## Order

1. **1 and 2** let a customer cancel a scheduled transfer. They need no proxy, and can be released alone.
2. **3 to 14** build the proxy, with a pretend bank for the tests. Nothing calls it yet.
3. **15 to 21** connect it. The behaviour changes in 20: from then on a payment reaches a bank.
4. **22** lets a customer cancel a payment in progress.
5. **23 to 25** remove what banks used before, and test the whole path with faults.

- **No real customers between 20 and 21.** Until 21, a lost message leaves a transfer waiting, and nothing asks.
- **Migrations and apps are deployed apart.** One that adds something goes before the app that uses it. One that removes something goes after the last app that uses it.
- **Apps that read a new value go before apps that save it.** An older app cannot read a transfer that waits for `SEND_TO_BANK`.
- **Each pull request that changes the API** also changes `TASK.md` and the other documents.

## Pull requests

Points are an estimate, with 4 as the most for one pull request.

| # | What it does | Points | Requirements |
|---|---|---|---|
| 1 | Add the column for a cancellation | 1 | none, not used yet |
| 2 | Let a customer cancel a scheduled transfer | 4 | C1, C2, C3, C4, C5, C15 for scheduled ones |
| 3 | Move the circuit breaker to a module of its own | 2 | none, no behaviour change |
| 4 | Add the contract of the proxy | 2 | none, not used yet |
| 5 | Add the tables of the proxy | 2 | none, not used yet |
| 6 | Accept and stop a payment | 4 | B19, B20, B22, B26, B27, B29, B35, B37 |
| 7 | Add a pretend bank | 2 | none, only tests |
| 8 | Send a payment to the bank | 4 | B2, B3, B23, B36, B38, B40 |
| 9 | Ask for the status, and send again | 4 | B4, B5, B7, B8, B9, B16, B17, B18, B24, B33, B39 |
| 10 | Take the messages of a bank | 3 | B15, B21, B41 |
| 11 | Save money that a bank sends back | 3 | B34, and B28 at the proxy |
| 12 | Ask the bank to cancel | 4 | B6, B25, C7 to C13, C17 at the proxy |
| 13 | Add the breaker, the metrics and the logs of the proxy | 3 | B12, B44, B45 |
| 14 | Add the app of the second bank | 2 | B22 |
| 15 | Let a transfer wait for a bank in the database | 1 | none, not used yet |
| 16 | Let one app listen to several topics | 3 | none, no behaviour change |
| 17 | Add the client of the proxy | 3 | none, not used yet |
| 18 | Send the ids of changed payments to Kafka | 3 | none, not used yet |
| 19 | Add the transfer that waits for a bank to the model | 3 | none, not saved yet |
| 20 | Give payments to the proxy, and save its results | 4 | B1, B11, B30, B31, B32, B42 |
| 21 | Ask the proxy when a message is lost | 4 | B10, B13, B14, B28, B43 |
| 22 | Let a customer cancel a payment in progress | 3 | C2 for payments of today, C6, C9, C14, C15, C16 |
| 23 | Remove the endpoints for bank events | 2 | none, see [removals](#what-leaves) |
| 24 | Drop the table of bank events | 1 | none |
| 25 | Test the path to the bank with faults and load | 4 | the service levels, and all of the above under load |

## What each one changes

### 1 and 2. Cancel a scheduled transfer

- **1:** `V24` adds `transfers.cancellation`, empty, `REQUESTED` or `REJECTED`. `CANCELLED` is allowed for both routes, as now. Each app that updates `transfers` gets the right to update the column.
- **2:** `CancellationController` in `apis.transfer`, and a service of its own, because `TransferServiceImpl` has 185 of 200 lines. `ScheduledTransfer.cancel` becomes a move to `WaitingTransfer.Return`.
  `FirstRequest.Send` keeps the wish, and `recorded` then gives `Return`. `ReasonCodes` shows `CUST` when `cancellation` is set, and `RATE_CHANGED` otherwise.
- **Statements for a cancellation:** 1 `SELECT ... FOR UPDATE` of the transfer and its quote, 1 `UPDATE` of the transfer. A repeat has only the first.
- **Tests:** each status, twice at the same moment, at the same moment as the payment date, before the ledger has answered, for both routes, and that the books agree after each.

### 3 to 5. The base

- **3:** module `circuit-breaker`, from `LedgerClientConfig` lines 45 to 80 and the call wrapper of `CircuitBreakerLedgerClient`. The metric and its name stay.
- **4:** module `bank-api`, with the service `BankPayments`: `Send`, `Find` for up to 100 ids, `Cancel`, `RequestCancellation`, `FindReturns`, `ConfirmReturn`.
- **5:** `flyway/bank-proxy`, with the four tables, and checks that a status fits the other columns. `payments` has a partial index on the time of the next step.
  The test of its migrations joins the matrix in `build.yml` and `security-scan.yml`.

### 6 to 9. A payment, from the contract to the bank

- **6:** module `bank-proxy` in the package `com.example.bankproxy`, and the app `bank-partner`. The types `Payment.*`, `LockedPayment`, the ids and the secret types.
  A rule of the build for this module refuses `default` in a `switch` over a sealed type. **Statements for `Send`:** 1 `INSERT ... ON CONFLICT DO NOTHING`, and 1 `SELECT` only for a repeat.
- **7:** test fixture `pretend-bank`, on the HTTP server of the JDK. It can be slow, answer nothing, fail, answer twice, say "not found" wrongly, and report later. It counts the payments for each id.
- **8:** `Committed<T>` in the module `database`, `SavedSend`, `BankTranslator`, the HTTP client, the worker and the claim.
  **Statements for a send:** 1 `SELECT ... FOR UPDATE SKIP LOCKED`, 1 `UPDATE` with the claim and the send, commit, the call, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE` with the answer.
- **9:** `StatusCheck`, `sendAgain`, `notPaid` and the times of the next step. The statements are those of 8.
- **Tests of 8 and 9:** the app is killed before the send is saved, after it, and after the call. Two instances run at once. An old status check arrives late. After each, the pretend bank has at most one payment for each id.

### 10 to 14. The rest of the proxy

- **10:** `POST /bank-messages`. The translator checks the signature over the raw body. **Statements:** 1 `INSERT` into `bank_messages`, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE`.
- **11:** `returns`, `FindReturns` and `ConfirmReturn`. A return also changes a time on `payments`, so that its message is sent.
- **12:** `CancellationRequest.Pending`, `Accepted` and `Rejected`. **Statements:** 1 `SELECT ... FOR UPDATE` of the payment, 1 `INSERT`, and 1 `UPDATE` with the answer.
  **Tests:** a cancellation and a send at the same moment, many times. No payment of the pretend bank has its money given back.
- **13:** the breaker before the send is saved. Metrics through the module `metrics`. A test reads every log line of all tests, and finds no name, account number or key.
- **14:** `bank-north`, with the format of `NorthBankEventRequest`. It runs the tests of the library.

### 15 to 19. The transfer side gets ready

- **15:** a migration that lets `IN_PROGRESS` wait for `SEND_TO_BANK` and `RESULT`. The publication has both columns already.
- **16:** `RetriesConfig` takes one `RequestHandler` today, and `RequestListener` reads only `waiting_for`. Both take several, each with its topic and delays.
- **17:** module `bank-client`, with one channel for each bank, the time limits and the breaker. A timeout is an answer.
- **18:** the settings of Debezium that are fixed today come from the environment: publication, table, columns, slot and topic. One Debezium runs for each proxy database.
  Its publication has the columns `id` and `status`. `debezium/test.sh` runs its cases for both sources.
- **19:** a waiting state for the bank beside `WaitingTransfer`, which stays for the ledger. `TransferRow` maps the two values. `LedgerRequest` keeps its four.

### 20 to 22. The switch

- **20:** `FirstRequest.Send.recorded` and `ScheduledTransfer.send` lead to `SEND_TO_BANK`. The handler of `transfer-consumer` calls the ledger or the proxy, by what the row waits for.
  It may read `users` and `accounts`, for the name and address of the sender. **Statements for a payment:** 1 `SELECT` with the sender, the call, 1 `SELECT ... FOR UPDATE`, 1 `UPDATE`. For a result the same.
- **21:** `findWaiting` and `countWaiting` take the request, so that the ledger is asked only for its own. The proxies are asked also while the ledger is down. The limits are 10 minutes for `SEND_TO_BANK` and 30 for `RESULT`.
- **22:** the endpoint of 2 takes payments in progress too. The consumer sees `cancellation` on the row, and calls the proxy.

### 23 to 25. The end

- **23 and 24:** see [what leaves](#what-leaves).
- **25:** `load/faults.sh` runs the two proxies and the pretend bank in place of `bank_events.sql`. New faults: a proxy killed, a bank that is slow, a bank that is down, a webhook that is lost, and
  cancellations during each. At the end: no payment twice at the bank, no payment there whose money went back, and the books agree.

## What leaves

| What | In | Replaced by |
|---|---|---|
| `POST /bank-events` and `POST /bank-events/north` | 23 | `POST /bank-messages` on the proxy of each bank |
| The answers `404` and `409` for a bank event | 23 | the proxy decides, and saves an answer that disagrees |
| `BankEventService`, its repository, and the types of `models.bankevent` that nothing else uses | 23 | the results of the proxy |
| The table `bank_events`, and the rights to it | 24 | `bank_messages` in each proxy database |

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
| A bank to the webhook | a signature over the raw body, a time limit of 5 minutes, and a limit on the size of the body | also only from the addresses of the bank |
| Keys of a bank | environment variables of its own app | the same |
| Names, addresses and account numbers | in the proxy database, and never in Kafka, a log or a metric | encryption of the disk, and a rule for how long they are kept |
| Users of the proxy database | one for the app, one for migrations, one for Debezium. The app cannot delete or change a table | the same |
| Who may cancel | no check, as for every endpoint today | a login, and the check of the owner |

## Audit of this plan

| Checked against | Result |
|---|---|
| Rules of the build: layers, 5 dependencies, 200 lines, one repository for each service | PASS. A new service for cancelling, because `TransferServiceImpl` has no room. None is loosened, and one is added in 6 |
| Published docs of each dependency | PASS, see [dependencies.md](dependencies.md) |
| Industry practice | PASS. One departure, with its reason, in [dependencies.md](dependencies.md#how-others-let-a-customer-cancel) |
| Security | PASS for local use. The gaps before a deployment are listed above |
| Each requirement has a pull request | PASS, checked by a script |
