# Decisions: the bank proxy, and cancelling a transfer

The ledger takes the money of a payment to another bank. The **bank proxy** then gives that payment to the bank, and reports how it ended. It is the only app that
talks to a bank. A customer can cancel a transfer until it is too late, and always sees whether that worked.

- [requirements.md](requirements.md): what the system shall do
- [dependencies.md](dependencies.md): the facts the design relies on, with their sources
- [plan.md](plan.md): the pull requests, the code they touch, and the audit
- [adr/0001-one-proxy-app-for-each-bank.md](adr/0001-one-proxy-app-for-each-bank.md): why, and what else was considered

## Flow

```
transfers row -> Debezium -> Kafka -> transfer-consumer -> gRPC: Send -> proxy saves the payment, and replies
proxy: save the send -> HTTP call to the bank -> save the answer
payments row  -> Debezium -> Kafka -> transfer-consumer -> gRPC: Find -> save the result -> the ledger
every 5 minutes: scheduler -> gRPC: Find, in case a message was lost
```

Example: Alice sends 100 USD to Bob at another bank.

1. The ledger takes the money and the fee. The transfer is `IN_PROGRESS`, and waits for `SEND_TO_BANK`.
2. `transfer-consumer` gives the payment to the proxy, which saves it as `PENDING` and replies at once.
3. The proxy saves the first send, so the payment is `IN_PROGRESS` there. It then calls the bank. The transfer waits for `RESULT`.
4. The bank answers "paid". The proxy saves `PAID`, and the transfer waits for `DELIVER`. Once the ledger has recorded that, it is `SETTLED`.
5. Had the bank not answered, the payment would stay `IN_PROGRESS`. The proxy asks for the status, and sends again only when the bank does not have it.

## Decision summary

| # | Decision | Resolved to |
|---|---|---|
| D1 | Who talks to a bank | Only the proxy. One library, and one app with its own database for each bank |
| D2 | From the transfer side to the proxy | gRPC with a deadline, from `transfer-consumer` and `scheduler`. Never from the request of a customer |
| D3 | From the proxy back | Debezium and Kafka carry the id. The receiver of the message asks the proxy over gRPC for the rest. A job asks too |
| D4 | When the proxy replies | Once the payment is saved, before the bank is called |
| D5 | Sending again | Ask first, and send only on "not found". 3 minutes after each send at the earliest, 3 sends at most, always with the same id |
| D6 | A payment that will not be made | `NOT_PAID` when the bank says that it failed. `CANCELLED` when the proxy stopped it before it was sent, or the bank cancelled it or never had it. The bank confirms each of them with a status |
| D7 | Cancelling a payment that was not sent | The proxy stops it by itself, and asks the bank for the status first. Only "not found" makes it `CANCELLED` |
| D8 | Cancelling a payment that was sent | A new request to the bank, with an id of its own, in the table `cancellation_requests`. Refused when the bank has none |
| D9 | Who can cancel | The customer, every transfer that is `SCHEDULED` or `IN_PROGRESS`. The proxy itself, when the bank does not have a payment after 3 sends |
| D10 | Correctness | The compiler refuses a wrong move. See [types](#types-that-refuse-a-wrong-move) |

## One library, one app for each bank

`bank-proxy` is a library. The app of a bank adds only its translation and its settings.

| The same for every bank, in the library | Different for each bank, in its app |
|---|---|
| the tables and their migrations | the body of a request: to send, to ask for the status, to ask for a cancellation |
| the gRPC contract with the transfer side | the codes and the body of a response, as one of our answers |
| the HTTP calls, the tries, the polling and the circuit breaker | the body of a webhook message, as one of our answers |
| the claim, the final result and the idempotency rules | how a request is signed, and how the signature of a webhook is checked |
| the webhook endpoint, the metrics and the logs | settings: address, keys, limits, how long "not found" is not trusted, and whether the bank takes a cancellation request |

- **Our answers** have the names of ISO 20022. The library knows only these, also when a bank has its own codes:

| What we do | ISO 20022 message | Answers |
|---|---|---|
| send the payment | `pacs.008` | `ACSC` paid, `RJCT` failed, `PDNG` in progress |
| ask for the status | `pacs.028` | the same, or "not found". The translator knows how its bank says that |
| ask for a cancellation | `camt.056` | `CNCL` cancelled, `RJCR` refused, `PDCR` in progress |
| get money back after "paid" | `pacs.004` | none |

- **The app implements one interface,** `BankTranslator`. It calls nothing, saves nothing and decides nothing.
- **A code that the translator does not know** is never taken as paid or failed. It counts as in progress, with an `ERROR` log, so the polling goes on and no money moves.
- **Each app has its own database,** with the same tables, and its own keys. When one bank or its app is down, the others go on.
- **The transfer side** finds the app by the bank of the transfer, from a setting.
- **The library brings its tests.** Each app runs them with its own translator and examples of the messages of its bank.
- **The first bank is a fictional one.** The app `fictional-bank-proxy` imports the library, as the app of a real bank would. It has a translator, a way to sign, and settings, and nothing else.
- **`fictional-bank` is the bank itself,** a small server that the tests call. It can be slow, fail, or answer wrongly.
- **`PARTNER` and `NORTH` are both fictional.** The same app runs once for each, with its own settings and its own database.
- **The build keeps the library reusable:** the library cannot use a class of an app, and has no name of a bank.

## The status of a payment

The transfer says what happened to the money, and the proxy what happened to the payment. So `CANCELLED` at the proxy does not always mean that the customer cancelled: the proxy also stops a payment that it could not send in time.

| Proxy | Means | Can become | Transfer |
|---|---|---|---|
| `PENDING` | the proxy has the payment, and saved no send | `IN_PROGRESS` or `CANCELLED` | `IN_PROGRESS`, waits for `SEND_TO_BANK` |
| `IN_PROGRESS` | a send was saved, and may have reached the bank | `PAID`, `NOT_PAID` or `CANCELLED`. A second send keeps the status | `IN_PROGRESS`, waits for `RESULT` |
| `PAID` | final | nothing. Money that comes back is a return of its own | `SETTLED`, and `RETURNED` once money came back |
| `NOT_PAID` | final. The bank said that the payment failed, and a status check confirmed it | nothing | `REJECTED` |
| `CANCELLED` | final. The proxy stopped it before it was sent, or the bank cancelled it or never had it, and a status check confirmed that | nothing | `CANCELLED` when the customer asked, and `REJECTED` otherwise |

- **What the transfer waits for says where the payment is.** With `SEND_TO_BANK`, the proxy has not said that it tried the bank. With `RESULT`, it has.
- **`SEND_TO_BANK` follows** once the ledger has recorded `SEND` of a payment for today, and on the date of a scheduled transfer. After money that was confirmed too late, `RETURN` follows in its place.
- **A result can come first,** while `SEND_TO_BANK` still waits. The proxy had the payment, and only its reply was lost:

| The proxy says | The transfer waits for |
|---|---|
| `PENDING` | `SEND_TO_BANK`, as before |
| `IN_PROGRESS` | `RESULT` |
| `PAID` | `DELIVER` |
| `PAID`, and money came back | `DELIVER`, with an early return. `RETURN` follows it |
| `NOT_PAID`, `CANCELLED` | `RETURN` |

- **A return shows that the bank paid.** When one reaches the proxy before "paid", the proxy saves `PAID` and the return in one transaction. A later "not found" or "failed" changes nothing.
- **A return after `NOT_PAID` or `CANCELLED`** disagrees with a final result, and the customer has the money already. So it is saved as such an answer, and a person is told.

### What the customer sees

The status changes only once the ledger has recorded what follows. Until then it stays as it was:

| At the proxy | `status`, before the ledger has recorded it | `status` after that | `cancellation` |
|---|---|---|---|
| anything that is not final | `IN_PROGRESS` | | `REQUESTED` after a cancellation, until it is decided. `REJECTED` when it is refused |
| paid | `IN_PROGRESS` | `SETTLED` | `REJECTED`, if one was requested |
| not paid, or cancelled for another reason than a request of the customer | `IN_PROGRESS` | `REJECTED`, with all the money back, also the fee | `REJECTED`, if one was requested |
| cancelled because the customer asked | `IN_PROGRESS` | `CANCELLED`, with all the money back, also the fee | `REQUESTED`, and then `ACCEPTED` |
| paid, and then sent back | `SETTLED` | `RETURNED`, with the money back but not the fee | `REJECTED`, if one was requested |

No status of the proxy is shown.

## From the transfer to the bank and back

1. The next request is saved with the answer of the one before, in one row change. Debezium turns that into the message, so nothing writes to Kafka itself. When Kafka is down, the row is saved and the message comes later.
2. The consumer reads the payment from the row, with the name and address of the sender, and calls the proxy. So names and account numbers do not go through Kafka.
3. **The proxy replies once the payment is saved.** It does not wait for the bank: at 100 payments a second and 2 seconds for each call, 200 calls would be open at any moment, and the consumer handles a few at a time.
4. The proxy hands the payment to a worker at once. When the instance stops before that, another one finds the row within a second.
5. The worker saves the send with the time, and calls the bank after the commit.
6. The answer of the bank comes in the reply, later through its webhook, or in the reply to a status check. All three go through the same rules.
7. The result is saved on the row of the proxy, and Debezium and Kafka bring its id to `transfer-consumer`, which asks the proxy for the result. The job in `scheduler` does the same every 5 minutes. So a lost, repeated or late message cannot carry a wrong status.

**Every connection has a time limit,** for connecting and for the answer:

| Connection | Limit |
|---|---|
| `transfer-consumer` and `scheduler` to the proxy | 1 second for a payment, 5 seconds for a list of up to 100 |
| proxy to the bank | 2 seconds to connect, 10 seconds for the whole answer with its body. Both are settings of the bank |
| proxy to its database | the same settings as the other apps |

### What makes each step safe to repeat

| Step | What stops a second payment |
|---|---|
| `transfer-consumer` to the proxy | the id of the transfer is the primary key. The same id with another amount or receiver is an error |
| two instances of the proxy | a claim on the row, which runs out after 60 seconds |
| proxy to the bank | the send is saved before the call, so after a crash the proxy asks first. Each send has the same id |
| bank to the proxy | the id of its message is unique, and a final result does not change |
| proxy to the transfer | a result is saved under the lock of the row, and only while the transfer waits for it |
| transfer to the ledger | the ledger records each request once |

## When a call to the bank gets an answer, or none

| The bank says | The proxy |
|---|---|
| paid | saves `PAID` |
| failed | asks for the status first. Only when that says "failed" too, it saves `NOT_PAID`. After a second or third send it counts only 3 minutes after the last one, because it can be about an earlier send |
| in progress, or nothing | asks for the status every 5 minutes, and does not send again |
| it does not have the payment | in the first 3 minutes after a send: the same as in progress. Later: sends it again with the same id, up to 3 sends in all. Then it asks for a cancellation, if the bank takes one |

- **The first final result wins.** A later answer that disagrees changes nothing. It is saved, with an `ERROR` log and a metric, and a person checks it with the bank.
- **Why "failed" is confirmed:** if we give the money back and the bank paid after all, the money is lost.
- **When nothing is final** 30 minutes after the first send, a person is told, and again after 12 hours. The polling goes on, and a late answer is accepted.
- **When a bank is down,** its circuit breaker opens. The proxy asks the breaker before it saves a send, so it knows which payments never left. After 3 tries within 5 minutes it sends those no more. The money goes back once the bank answers again, and says that it does not have them.
- **Nigeria** fines a failed transfer that is not refunded within 24 hours, when someone complains. Both alerts come well before that. See [the ledger's dependencies](../ledger-service/dependencies.md#instant-payments).

### When "not found" is trusted

Right after a send, a bank can say that it does not have a payment that it is still working on. A second send at that moment could pay twice. So each bank has a setting: how long
after a send its "not found" is not trusted. The default is **3 minutes**. The time starts again with each send. With a bank that always says "not found":

| After | The proxy |
|---|---|
| 0 | send 1 |
| 3 minutes | checks. Not found: send 2 |
| 6 minutes | checks. Not found: send 3 |
| 9 minutes | checks. Not found: asks for a cancellation, if the bank takes one. With `CNCL` or `NOOR`, and one more "not found", the payment is `CANCELLED` |

**Accepted risk:** a bank that does not promise to pay only once for an id, and says "not found" after this time although it has the payment. It can then pay twice, or pay after the money went back. Signal: two payments for one id in its
settlement report. Each bank is asked for both before it is connected.

## Cancelling

A customer asks with `POST /transfers/{id}/cancellation-requests`. The answer is `202` with the transfer, because the result can come later. Asking again changes nothing, and gets the same answer.

| The customer sees | Answer |
|---|---|
| `SCHEDULED` or `IN_PROGRESS` | `202` |
| `CANCELLED`, because the customer asked for it | `202`, the same as before |
| anything else that is finished | `409`. Money that was paid comes back only as a return |

**`202` says that the request is saved, and not that the transfer is cancelled.** What follows depends on what the transfer waits for:

| The transfer waits for | What happens |
|---|---|
| nothing, and is `SCHEDULED` | it waits for `RETURN` at once, and becomes `CANCELLED` |
| `SEND`: the ledger has not said yet whether it took the money | once the money is taken, also when that is confirmed late, `RETURN` follows in place of the next request, and the transfer becomes `CANCELLED`. When it was never taken, the transfer is `REJECTED`, and so is the cancellation |
| `SEND_TO_BANK` or `RESULT` | the consumer asks the proxy, see below |
| `RETURN`, and is `SCHEDULED`: the rate fell too far | it becomes `CANCELLED`, as it would have, with the reason `CUST` |
| anything else: `PAY`, `DELIVER`, or `RETURN` after a failure | nothing can stop it any more. `cancellation` is `REJECTED` at once, no proxy is called, and the transfer ends as it would have |

- **`transfer-service` decides this alone,** from its own row, under the lock of that row. It calls no other app.
- **No answer is not a yes.** The money goes back only once the proxy says `CANCELLED` or `NOT_PAID`. When the proxy does not answer, the consumer and the job ask again.
- **The wish is saved on the transfer,** in the new column `cancellation`. That row change makes the message for the consumer.
- **Only the owner may cancel.** Until there are logins, no endpoint checks that, and `transfer-service` must not be reachable from the internet. A transfer that does not exist is `404`.

### At the proxy

There are two calls, because only a customer may take back a payment that was sent:

| Call | Used by | `PENDING`, or an unknown id | `IN_PROGRESS` | Final |
|---|---|---|---|---|
| `Cancel` | the job, 10 minutes after `SEND_TO_BANK` began to wait | stops the payment, and asks the bank | nothing changes | nothing changes |
| `RequestCancellation` | a customer | stops the payment, and asks the bank | saves a cancellation request, or answers that the bank takes none | nothing changes |

A send, a result and a cancellation all lock the row of the payment first. So a payment is sent or stopped, and never both.

**A payment that was never sent is confirmed by the bank too,** whoever cancels it. The proxy saves a cancellation request, so that no worker sends the payment any more, and asks the bank for the status:

| The bank says | What happens |
|---|---|
| it does not have it | `CANCELLED`, and the money goes back. This "not found" needs no waiting time, because there is no send that could still arrive |
| it has it | our own row is wrong. The payment becomes `IN_PROGRESS`, no money goes back, and a person is told. The proxy never sends it, and asks for the status as after its last send. A request of the customer goes on to the bank, and one of ours is removed, because it never went there |
| nothing | the proxy asks again, and the money stays. A person is told after 30 minutes, and after 12 hours |

- **Asking again changes nothing.** While a request is open, a second call gets its state. The times of the alerts go on, and only a customer changes where the request came from.
- **When the bank is down, the money waits for it.** That is the price of never giving money back on our own word alone.
- **The call has the amount and the currency,** so that an answer about an id that the proxy did not know can be checked too.
- **A `SCHEDULED` transfer before its date** was never given to a proxy, so no bank is asked.
- **Only `CANCELLED` or `NOT_PAID` lets the money go back,** and both need a status of the bank.
- **The caller says what it knows.** When the transfer already waits for `RESULT`, the proxy must have a send. If it has no payment, or one that is `PENDING`, data was lost. It then changes nothing and
  answers with an error, and a person is told. The same holds for `Find`.
- **Each answer has the state of the cancellation,** and whether the payment ended because of it. So the transfer knows whether to become `CANCELLED` or `REJECTED`. When the bank decides a cancellation,
  the row of the payment changes too, so that a message is sent.

**Each cancellation says where it came from,** in `requested_by` on a cancellation request and in `cancelled_by` on the payment:

| Value | Who, and when |
|---|---|
| `CUSTOMER` | the customer asked, before the send or after it |
| `TIME_LIMIT` | our job, because the payment was not sent within 10 minutes |
| `BANK_UNAVAILABLE` | the proxy, because the circuit breaker of the bank was open for all 3 tries |
| `NOT_FOUND` | the proxy, because the bank did not have the payment after 3 sends |

- **When the proxy asked first and the customer cancels then,** the request becomes one of the `CUSTOMER`, because the customer has to see how it ends.
- **Whether it was stopped before a send or by the bank** is seen from the time of the last send, which is empty when there was none.
- **The transfer** shows it by its reason. `CANCELLED`: `CUST` for the customer, and `RATE_CHANGED` when the rate fell too far. `REJECTED`: the ISO 20022 codes `AB03` for `TIME_LIMIT`, `AB07` for `BANK_UNAVAILABLE`, and `AB06` for `NOT_FOUND`.
- **The log** has it too: the line of each cancellation, and the metric, have the value. When the customer cancels after the proxy has asked, the line of the first request still says `NOT_FOUND`.

### At the bank

A cancellation request is a new message with its own id. It also has the id of the payment, and so has each answer. That links them:

| Message | Its own id | Names the payment |
|---|---|---|
| payment, `pacs.008` | the id of the transfer | |
| cancellation request, `camt.056` | the message id in the row of `cancellation_requests` | yes |
| answer, `camt.029` | one of the bank | yes |
| money sent back, `pacs.004` | one of the bank | yes |

This is only for a payment that was sent, or that the proxy tried to send. The send is saved before the call, so the row shows both. For a payment without a saved send, the bank gets no cancellation request, and is only asked for the status.

The request goes out at once. Only a call for the same payment that is still open comes first. Then the proxy asks for the status, and the answers decide:

| The bank answers | The request | The payment |
|---|---|---|
| `CNCL`, it is cancelled | `ACCEPTED` | `CANCELLED` once the status is "failed", or a "not found" that is [trusted](#when-not-found-is-trusted). After more than one send, "failed" is trusted only after that time too, because it can be about an earlier send. "Paid": `PAID`, and the money comes only as a return |
| `RJCR` with `NOOR`, it never had the payment | stays `PENDING` | is never sent again. The proxy cancels it: `CANCELLED` once a "not found" is trusted. If it turns up at the bank before that, one new request goes out |
| `RJCR` with another reason, such as a payment that was processed | `REJECTED` | the status decides: `PAID`, or `NOT_PAID` when it failed. Otherwise it goes on as if nobody had asked |
| `PDCR`, not decided yet | stays `PENDING`, and is not sent again | stays `IN_PROGRESS`, and the status decides |
| nothing | stays `PENDING`, and is sent again every 5 minutes with the same id | stays `IN_PROGRESS`, and the status decides |

- **How often the proxy asks for the status:** at once after each answer to the request, and every 10 seconds in the first 3 minutes after the request, and once more as soon as "not found" is trusted. After that, every 5 minutes. All three are settings of the bank.
- **Why "not found" waits for its time also here:** a send without an answer can still reach the bank. Money that goes back before that could be paid twice. So only this one case waits, until 3 minutes after the last send. The check that counts is one that was asked after that time.
  The cancellation itself does not wait. A bank that gets a payment even later is the accepted risk that is named there.
- **Why the status is asked after `CNCL`:** the standard has one request for two cases. It stops a payment that was not processed, and asks for the money of one that was. Only the money itself, `pacs.004`, shows the second.
- **The proxy may have asked already,** when the bank did not have the payment after 3 sends. When the customer cancels then, the proxy saves that in `requested_by` of the same request, and the transfer becomes `CANCELLED` if it succeeds.
  When only the proxy asked, the customer sees no cancellation.
- **One request for each payment.** Europe's rules for instant payments allow one recall. The id of the payment is the key of the table, and that holds it. Only after `NOOR`, when the bank has the payment later,
  one second message goes out with a new message id. A second `NOOR` counts as a refusal for another reason. So the two can never go on asking and refusing.
- **A payment that becomes `PAID` or `NOT_PAID` ends an open request:** it becomes `REJECTED` in the same transaction, also when it was not sent yet. A payment that becomes `CANCELLED` makes it `ACCEPTED` in the same way. So no request stays open for a payment that is final.
- **While the request is `PENDING` or `ACCEPTED`, the payment is not sent again.** After a `RJCR` that is not `NOOR` it can be, on a trusted "not found".
- **An answer names the message id of the request.** One for an older message id is saved, and changes nothing. Where a bank does not name it, the reply to the call shows it, and a webhook message counts only when no second
  message was sent.
- **The first answer to a message id counts,** except that `PDCR` can be followed by a final one. A later answer that disagrees is saved, and a person is told. The status of the payment still decides about the money.
- **The amount and the id in an answer must match the payment.** Otherwise nothing changes, and a person is told.

## Types that refuse a wrong move

Each status is a record of a sealed type, and has only its own moves:

| Side | Type | Moves |
|---|---|---|
| Proxy | `Payment.Pending` | `send`, `requestCancellation`, `cancelled`, `foundAtBank` |
| Proxy | `Payment.InProgress` | `sendAgain`, `paid`, `notPaid`, `requestCancellation`, `cancelled` |
| Proxy | `Payment.Paid`, `Payment.NotPaid`, `Payment.Cancelled` | none |
| Transfer | `BankTransfer.InProgress` that waits for `SEND_TO_BANK` | `sent`, and each result |
| Transfer | `BankTransfer.InProgress` that waits for `RESULT` | each result |
| Transfer | `ScheduledTransfer` | `send`, `cancel` |

| Protection | How | What it stops |
|---|---|---|
| Proof of a commit | `Database` gives a `Committed<T>` after the commit, and nothing else can make one. The call that sends takes a `SavedSend`, which needs a `Committed<Payment.InProgress>` | calling the bank before the send is saved |
| Proof of a lock | only the repository makes a `LockedPayment`, by locking the row. Each move that is saved needs one | changing a payment without its lock |
| Proof from the bank | `sendAgain` needs a `StatusCheck.NotFound`. `notPaid` needs a `StatusCheck.Failed`, and `cancelled` a `ConfirmedCancellation`, which is made only from a request that the bank accepted, or answered with `NOOR`, or from one for a payment without a send, and a trusted status check after it. A reply to a send is another type | giving money back, or sending again, on a guess |
| A type for each id | `PaymentId`, `CancellationRequestId`, `BankMessageId` | two ids in the wrong order |
| Answers as values | a timeout is the answer `Unknown`, and not an exception. `@CheckReturnValue` on the clients | an answer that nobody handles, or "we do not know" taken as "failed" |
| Secrets | names, account numbers and keys have types whose text is `***` | personal data in a log |
| No `default` | a rule of the build for the library: a `switch` over a sealed type has none | a new state that some place forgets |

**What is checked at run time,** because only the row and the clock know it:

- A status check has the number of the send that it was asked after. An older one is refused under the lock.
- The 3 minutes, and the limit of 3 sends.
- A `SavedSend` can be used once, and runs out after 30 seconds. The app does not start unless those 30 seconds and both limits of a call together are shorter than the claim, and the claim shorter than the 3 minutes.
  **Accepted risk:** a pause between this check and the call. Then a bank that does not promise to pay only once for an id can pay twice.

**These types end where the app ends.** Between instances and across a crash, the lock of the row, the unique ids and the status check do the work.

## Data

New tables in the database of each proxy:

| Table | Holds | Key |
|---|---|---|
| `payments` | sender, receiver, amount, currency, status, number and time of the last send, next step and its time, claim, reason, `cancelled_by` | the id of the transfer |
| `cancellation_requests` | the reason, `requested_by`, the status `PENDING`, `ACCEPTED` or `REJECTED`, the last answer of the bank with its reason, the times, how many messages were sent, and the id of the last one, which is unique | the id of the payment |
| `returns` | the payment, the amount, the reason, and when the transfer side has saved it | the payment |
| `bank_messages` | the payment, the id and the code of each webhook message, and of each answer that disagrees. No name and no account number | its own id. The id of a webhook message is unique, and an answer to a call has none |

In the transfer database: the column `cancellation` on `transfers`, empty, `REQUESTED` or `REJECTED`. `ACCEPTED` needs no value, because the status then is `CANCELLED`. The checks on the status
let `IN_PROGRESS` wait for `SEND_TO_BANK` and `RESULT`. The table `bank_events` leaves at the end.

**A confirmed commit must not be lost,** because a send that is missing from the row would count as never made. So the rule of [the ledger](../ledger-service/decisions.md) holds here too: with a standby, a commit waits
for it, and the app sets `synchronous_commit` to `on` for its own connections.
**An answer that only reads waits too,** a repeat of `Send` as well as `Find`. After a restart, a commit that the standby does not have yet can be read. So such an answer first writes a small message to the log of PostgreSQL, as in the
ledger, and commits it. The Debezium of the proxy leaves these messages out.

**Returns:** a `SETTLED` transfer waits for nothing, so no job would ask for a lost message about its return. So the job asks each proxy for the returns that the transfer side has not confirmed, and confirms each one after it is saved.

**Accepted risk:** a bank whose message about a return never arrives. A `PAID` payment is not asked about again. The webhook answers with success only once the message is saved, so a bank can repeat it. Each bank is asked how
long it does, and whether a repeat has a new time. Signal: a return in its settlement report that we do not have.

## What changes for the API

| Today | With this change |
|---|---|
| A transfer cannot be cancelled | `POST /transfers/{id}/cancellation-requests`, and the field `cancellation` on a transfer |
| `CANCELLED` always has the reason `RATE_CHANGED` | After a cancellation of the customer it has `CUST`, "Cancellation requested by the Debtor" |
| Banks report to `POST /bank-events` and `/bank-events/north` on `transfer-service`, without a check of who calls | They report to a webhook on their own proxy, which checks a signature. Both endpoints leave |

## Decided while planning, open to veto

| # | Decision | Reason |
|---|---|---|
| P1 | The waits between the proxy and the bank are a time on the row, and not retry topics of the module `retries` | A bank gets "wait, check, then send". Each step needs the row and its lock, and the proxy then needs neither Kafka nor Redis. From the transfer side to the proxy, `retries` does it as for the ledger |
| P2 | A message from the proxy has only an id, and its receiver asks for the rest | A message can be old, and the answer to a question is not. The job then does exactly the same |
| P3 | The library and `fictional-bank-proxy` are two modules of this build | The app imports the library as a dependency. An app in a repository of its own needs a published version, which nothing here needs yet |
| P4 | Each proxy database is on a server of its own | The users of the present server already have 96 of its 100 connections |
| P5 | `CNCL` is confirmed with a status check | The same caution as for "failed", because both give money back |
| P6 | The scheduled part of cancelling comes first | It needs no proxy |
| P7 | The circuit breaker moves out of `ledger-client` into a module of its own | The proxy, its client and the ledger client need the same one |
| P8 | "Not found" for a payment without a send is trusted at once | The 3 minutes are for a send that can still arrive, and here there is none |

## Out of scope

- A real bank, its keys and its contract. The tests use the fictional one
- Logins, the check of the owner, and encryption between our apps. All three are required before a deployment
- A tool with which a person settles a payment, and the comparison with the settlement reports of a bank. So a payment that the bank does not have stays `IN_PROGRESS`, with its money in transit, when the bank takes no cancellation request, does not answer it, or refuses it for another reason than `NOOR`
- Asking for money back after `PAID`
- Batched payments, cutoffs and bank holidays
