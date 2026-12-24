# Decisions: the ledger as its own service

The ledger entries and the balances live in a database of their own. One internal app writes it, `ledger-service`, and one reads it, `ledger-reader`. The transfer app
says what happens to a payment. Only the ledger changes a balance, and only the ledger decides which of our own accounts
the money passes through. A customer still hears "not enough money" in the same
request, and no crash or lost reply loses money or moves it twice.

- [requirements.md](requirements.md): what the system shall do
- [dependencies.md](dependencies.md): the facts the design relies on, with their sources
- [plan.md](plan.md): the pull requests, the code they touch, and the audit
- [adr/0001-split-the-ledger.md](adr/0001-split-the-ledger.md): why, and what else was considered
- [adr/0002-one-writer.md](adr/0002-one-writer.md): why one copy writes

## Flow

```
in the request:  save transfer, waiting -> gRPC, 200 ms, one try -> save the answer -> reply
in all others:   transfers row -> PostgreSQL log -> Debezium -> Kafka -> transfer-consumer -> gRPC -> save the answer
after 5 minutes: scheduler asks the ledger what it has -> save the answer, or send the step again
```

Example: Alice sends 100 USD to Bob at another bank, with a fee of 1 USD.

1. The transfer is saved as waiting for `HOLD`.
2. The ledger holds 101 USD and answers. The transfer waits for nothing, and Alice gets `PENDING`.
3. With 50 USD in the account, the ledger refuses, and Alice gets `422`.
4. With no answer in 200 ms, Alice gets `PENDING`. The consumer repeats the same hold. When the first one did arrive,
   the ledger finds it and gives the same answer.
5. The bank reports `SETTLED`. The event is saved with the step `POST`, and the consumer carries it out.

## Decision summary

| # | Decision | Resolved to |
|---|---|---|
| D1 | Where balances live | With the ledger entries: one database, one transaction |
| D2 | Save or call first | Save the transfer first, then call |
| D3 | Protocol | gRPC with Protobuf, from the transfer side to the ledger only, with a deadline of 200 ms, which is a setting |
| D4 | Retries | Debezium on the `transfers` table is the only path that carries out a step again: 3 tries within 5 minutes. No outbox table, no retry in the request, and gRPC retries are off |
| D5 | Repeats | A step has one answer, forever, also a refusal. The same recorded step with other amounts is an error |
| D6 | No answer in 5 minutes | The transfer is in manual confirm. A job asks the ledger what it has, and settles the transfer by that answer |
| D7 | Where the consumer runs | In its own app, `transfer-consumer`. `scheduler` acts on the clock, a consumer on messages |
| D8 | Names of steps | The ledger movement. The status says whether the transfer is scheduled |
| D9 | Migrations | Their own process and database user. The apps cannot change the schema, drop or delete |
| D10 | Encryption between our apps | Not in this change, because nothing is deployed. It is required before a deployment |
| D11 | Who does the bookkeeping | The ledger. The transfer side names the sender, the receiver or the bank, the amounts and the currencies. See [bookkeeping](#bookkeeping) |
| D12 | How the ledger saves | One copy writes, with a lock and a queue, and a spare waits. `ledger-reader` reads, in any number of copies. See [ADR 0002](adr/0002-one-writer.md) |

## Steps

The status and the step together say what is waiting and what it becomes. Transfer 7 is the example.

| Status and step | Used when | Ledger transactions | Becomes |
|---|---|---|---|
| `PENDING`, `HOLD` | a bank sends it today | `7:HOLD` | `PENDING` |
| `PENDING`, `MOVE` | it stays inside, today | `7:MOVE` | `COMPLETED` |
| `SCHEDULED`, `HOLD` | the payment date is later | `7:HOLD` | `SCHEDULED` |
| `SCHEDULED`, `MOVE` | the date came, and it stays inside | `7:CANCEL`, `7:MOVE` | `COMPLETED` |
| `SCHEDULED`, `HOLD_PAYOUT` | the date came, and a bank sends it at the rate of the day | `7:HOLD:PAYOUT` | `PENDING` |
| `SCHEDULED`, `CANCEL` | the rate fell too far | `7:CANCEL` | `CANCELLED` |
| `PENDING`, `POST` | the bank settled | `7:POST` | `SETTLED`. After an early return, `REVERSE` waits next |
| `PENDING`, `CANCEL` | the bank refused | `7:CANCEL` | `REJECTED` |
| `SETTLED`, `REVERSE` | the bank sent the money back | `7:REVERSE` | `RETURNED` |

- **Two currencies:** there is one ledger transaction for each, such as `7:POST` and `7:POST:PAYOUT`. A step records all of
  them or none. A hold at the rate of a later day has only the sender's currency at first.
- **No step:** a scheduled bank transfer with a fixed price has both currencies held from the start. On its day it becomes
  `PENDING` without a step.
- **First step:** the first three rows of the table. Only a first step can be refused for lack of money, or closed.
- **History:** the id of a ledger transaction says what it was, so no column for the step is needed.
- **Amounts:** the transfer service sends the amounts of the transfer row and its quote. A repeat asks for the same amounts,
  because the rate of the day is saved before the call.

### Bookkeeping

The transfer service sends one of eight requests. It names no account of ours, and sends no list of entries.

| Request | Says | Sent for |
|---|---|---|
| `hold` | the whole payment | `HOLD` |
| `hold_sent` | the sender's side only | `HOLD`, when the rate of the payment date counts |
| `hold_payout` | what a bank will pay | `HOLD_PAYOUT` |
| `pay` | the whole payment | `MOVE` today |
| `pay_held` | the whole payment | `MOVE` of a scheduled transfer |
| `post`, `cancel`, `reverse` | only the transfer | `POST`, `CANCEL`, `REVERSE` |

A payment is the sender's account, the sent amount, the fee and the sender's currency, then the receiver, the received amount
and the receiver's currency. The receiver is a customer's account or a bank. The ledger does not get the exchange rate: both
amounts are final, and a third number could only disagree with them. The rate stays on the quote.

Alice sends 300 USD at 0.92 to someone at the bank `PARTNER`, with a fee of 3 USD. The ledger records:

| Ledger transaction | From | To |
|---|---|---|
| `7:HOLD` | Alice, 303 USD | our exchange account, 300 USD, and our fee account, 3 USD |
| `7:HOLD:PAYOUT` | our exchange account, 276 EUR | the clearing account of `PARTNER`, 276 EUR |

| The payment | The account in the middle |
|---|---|
| to someone at a bank | the clearing account of that bank |
| to a customer, today | none |
| to a customer, on a later date | our account for money in transit, until the date |
| to another currency | our two exchange accounts, one for each currency |

- **One sender, one receiver:** a ledger transaction takes money from one account and gives it to one other, and to our fee
  account. The type says whether it holds, pays, releases or gives back.
- **No amounts to get wrong:** a post, a cancel and a reversal have none. The ledger finds the hold or the post that they
  finish, and it is an error when that does not exist or is finished already.
- **The fee** is worked out by the transfer service. The ledger knows only the amount and which account it belongs to.

### A bank event while a step waits

| Waiting | Event | Answer |
|---|---|---|
| `HOLD`, `MOVE`, `HOLD_PAYOUT` | any | `409`, and nothing changes. The bank was not asked yet |
| `POST` | `RETURNED` | Saved. `POST` stays, and `REVERSE` follows it |
| `POST`, `CANCEL`, `REVERSE` | any other | The same as today once the step is done |

The check that the transfer belongs to this bank comes first. Otherwise it is `404`, as today.

### Answers of the ledger

| Answer | Meaning | The transfer |
|---|---|---|
| recorded | done now or before | moves on |
| refused | too little money, or closed before | `REJECTED` |
| error | other amounts for the same step, an unknown account, or a step that cannot follow what is recorded | keeps waiting, with an `ERROR` log and a metric |
| none | too late, or not reachable | keeps waiting, and is tried again |

An error ends the message, and no other try follows. The first message of a new transfer can still make one more call after its
request got an error. That is safe, because the ledger answers with the same error and changes nothing. The customer's request answers as when there is no answer.

## Retries

One rule holds for every call to another system: **try 3 times within 5 minutes, then poll every 5 minutes until there is
a final answer.**

| Phase | What happens |
|---|---|
| Try | the call is made up to 3 times, always with the same id. A bank gets its 3 sends further apart: wait, check, then send. See [when "not found" is trusted](#when-not-found-is-trusted) |
| Poll | a job asks every 5 minutes what the other side has. "In progress" and no answer mean the same: keep polling, and do not send again |
| Person | at the limit of the step, a person is told. The polling never stops because of it, so a late answer still settles the transfer |

A payment has a result, or a person has it, within about **1 hour**. Each step has its part of that:

| Step | Limit | At the limit |
|---|---|---|
| Hold the money: `HOLD`, `MOVE`, `HOLD_PAYOUT` | 15 minutes | A first step that the ledger does not have is closed: `REJECTED`. Otherwise a person |
| Give it to the proxy: `SEND` | 10 minutes | A payment that was not sent yet is [cancelled](#cancelling-a-payment) at the proxy, and the hold is released. No answer: a person |
| Wait for the bank: `RESULT` | 30 minutes | A person |
| Record the result: `POST`, `CANCEL`, `REVERSE` | 5 minutes | A person, at the next run of the job |

- **Why the bank has the most:** a payment that was sent cannot safely be cancelled. We can only wait for the answer.
- **When it counts:** from the moment the step begins to wait. The job sees a limit at its next run, up to 5 minutes later.
- **A scheduled transfer** begins at its payment date.

The code of the rule is one module, `steps`. It has the listener, the retry topics, the limits, the job that asks, and the
metrics. An app adds only what is its own: how to make the call, and how to ask. This plan builds the steps that go to
the ledger. The proxy and the bank use the same module later.

There is one retry topic for each delay. So the topics are the limit: after the last one there is nowhere to go. Every app
that uses the module has its own topics. It gives the delays with its handler, because a bank needs longer ones.

| Try | Starts after | From |
|---|---|---|
| 1 | at once | the main topic |
| 2 | 30 seconds more | retry topic 1 |
| 3 | 3 minutes more | retry topic 2 |

- **A new transfer:** its request made try 1, so the consumer makes the other 2.
- **Total:** 3 tries in 3 minutes and 30 seconds. That leaves time for late messages within the 5 minutes.
- **Before each try** the consumer reads the row, and skips it when the step is done.
- **Age:** it leaves a first step younger than 5 seconds to its request, and the message goes to retry topic 1. It skips a
  first step older than 15 minutes, because only the job settles that one.
- **A message** has only the id and the step. Order does not matter, because the row says what to do.

## Circuit breaker

When the other side is down, calling it for every transfer only makes customers wait. So every call to another system
has a circuit breaker, also between our own apps: before the writer and the reader of the ledger now, and later before the proxy and before each bank.

| State | What happens | Changes when |
|---|---|---|
| Closed | every call is made | half of the last 20 calls got no answer: it opens |
| Open | no call is made, and that counts as no answer at once | the wait passed, 1 second for the writer of the ledger and 10 seconds for all others: it lets a few calls through |
| Half open | 3 calls are made, and the rest get no answer at once | fewer than half fail: it closes. Otherwise it opens again |

- **Only a missing answer counts as a failure.** A refusal or an error is an answer, so the other side is up.
- **An open breaker never rejects a transfer.** The customer sees `PENDING` at once, and not after 200 ms. The tries and the
  job go on as in [retries](#retries).
- **Reads of accounts and quotes** go through it too. When it is open, they answer `503` at once.
- **The job has no breaker.** It makes one call every 5 minutes while the ledger is down, and must see when it is back.
- **Each copy of an app has its own,** in memory. After a restart a few calls are enough to open it again.
- **Why 1 second for the writer:** its spare takes over in about 0.3 seconds. A wait of 10 seconds would hold back payments long after that.
- **Settings:** the 20 calls, the half, the two waits and the 3 calls. A metric shows the state.

### When the writer changes

| What happened | The spare saves after | A payment sent in that time |
|---|---|---|
| The writer stopped, or a new version is rolled out | about 0.3 seconds, and up to 1 second more for the breaker | `PENDING`, and done by the consumer about 30 seconds later |
| Its machine is gone | about 6 seconds. The apps stop calling it after about 12 | the same. A call that still goes to the lost machine gets no answer |

A new payment gets one try in its request, because D4 leaves every other try to the consumer. No payment is lost or done twice.

## Manual confirm

A transfer whose step has waited for 5 minutes is in manual confirm. The customer still sees `PENDING` or `SCHEDULED`.
It needs no column, because `waiting_since` says it.

A job in `scheduler` runs every 5 minutes. It asks the ledger what it has for these steps, up to 100 in one
call with 5 seconds to answer. At an estimated 5 ms per step, a full call takes half a second.

| The ledger | First step | Later step |
|---|---|---|
| recorded it | the transfer moves on, as with any answer | the same |
| refused it | `REJECTED`, with the reason of the ledger | cannot happen |
| does not have it | Up to 15 minutes old: the same as a later step. Older: it closes the step, so a late call is refused from now on. `REJECTED` with `AB03` | The job saves the row again, so Debezium sends it and it gets 3 new tries |
| answers with an error | other amounts, or, when it should close the step, an unknown account or another saved step of the transfer: keeps waiting, with an `ERROR` log | other amounts: the same |
| does not answer | nothing changes, and the run ends | the same |

- **Why close it:** only looking is not enough. The first call can still arrive after the look, and hold money for a
  transfer that we reported as rejected. The ledger looks and closes in one transaction.
- **What the 15 minutes mean:** an outage of the ledger of about 10 minutes costs no transfers. After a longer one, the
  transfers whose hold never arrived are `REJECTED`, and their customers can send again. No money was held.
- **The person:** each run starts with counting the steps that are past their limit, and reports the number in one `ERROR` log
  and a metric. So the report does not wait for the calls. A step with a limit of 5 minutes counts from 10 minutes on, because
  the job asks for it at 5 minutes for the first time.
- **A long run:** the next run starts when this one ends. After an outage of an hour a run can take about an hour, see the
  [estimate](dependencies.md). A first step can then be closed later than after 15 minutes, which is safe. The age of the
  oldest step is a metric of its own, and does not wait for the run.
- **No end:** the job polls until there is a final answer. A step that waits long costs one more entry in a call of 100.
- **Without Redis** the job still runs, maybe in two copies at once. That is safe, because the ledger gives the same answer
  again, and an answer is saved only if the transfer still waits for that step.
- **Settings:** the delays, the 5 minutes, the limit of each step, the size and the deadline of a call, and the
  time between runs.
- **A look does not work the step out.** When the ledger has nothing for it, it says so, also when the step could not follow what is recorded. So a
  step that breaks the writer cannot break it through the look. The consumer then gets the error when it repeats the step.

## Sending to a bank

No bank is called yet. These rules are for later, and no pull request of this plan builds them.

Payments go by an instant system, one at a time and at any time. Only a **bank proxy** talks to a bank.

**One module, one project for each bank.** `bank-proxy` is a library with its own versions. A bank gets a standalone project,
which can be in a repository of its own. It imports the library, and adds only the translation and its settings.

| The same for every bank, in the library | Different for each bank, in its project |
|---|---|
| the tables and their migrations | the body of a request: to send, to ask for the status, to ask for a cancellation |
| the gRPC contract with the transfer service | the codes and the body of a response, as one of our answers |
| the HTTP calls, the tries, the polling and the circuit breaker | the body of a webhook message, as one of our answers |
| the claim, the final result and the idempotency rules | how a request is signed, and how the signature of a webhook is checked |
| the webhook endpoint, the messages to the transfer service, the metrics | settings: address, keys, limits, how long "not found" is not trusted, and whether the bank also cancels a payment that it does not know |

- **Our answers** have the names of ISO 20022. The library knows only these, also when a bank has its own codes:

| What we do | ISO 20022 message | Answers |
|---|---|---|
| send the payment | `pacs.008` | `ACSC` paid, `RJCT` failed, `PDNG` in progress |
| ask for the status | `pacs.028` | the same, or "not found". ISO 20022 has no answer of its own for that, so the translator knows how its bank says it |
| ask for a cancellation | `camt.056` | `CNCL` cancelled, `RJCR` refused, `PDCR` in progress |
| get money back after "paid" | `pacs.004` | none |

- **The project implements one interface,** `BankTranslator`. It calls nothing, saves nothing and decides nothing.
- **A code that the translator does not know** is never taken as paid or failed. It counts as in progress, with an `ERROR` log,
  so the polling goes on and no money moves.
- **Each project has its own database,** with the same tables, and its own keys. When one bank or its app is down, the others
  go on.
- **A fix in the library** reaches a bank when its project takes the new version.
- **The transfer service** finds the app by the bank of the transfer, from a setting.
- **The library brings its tests.** Each project runs them with its own translator and examples of the messages of its bank.

| Step on the row of the transfer | What the consumer does | Then |
|---|---|---|
| `HOLD` | asks the ledger to hold the money | `SEND` |
| `SEND` | gives the payment to the proxy | `RESULT` |
| `RESULT` | nothing. The job asks the proxy, in case the message with the result was lost | `POST`, or `CANCEL` |
| `POST`, `CANCEL` | tells the ledger that it was paid, or that it was not | `SETTLED`, or `REJECTED` |

`SEND` follows whenever a bank transfer becomes `PENDING` with its hold recorded. That is after `HOLD`, after `HOLD_PAYOUT`,
and on the date of a scheduled transfer with a fixed price. A result that arrives while `SEND` still waits is accepted, and
replaces it: the proxy had the payment, and only its reply was lost. A `RETURNED` is then saved as an early return.

1. The next step is saved with the answer of the one before, in one row change. Debezium turns that into the message, so
   nothing writes to Kafka itself. When Kafka is down, the row is saved and the message comes later.
2. The consumer reads the payment from the row and calls the proxy. So names and account numbers do not go through Kafka.
3. The proxy is idempotent, on each side:
   - **From the transfer service:** the id of the transfer is the primary key. The same call again finds the row and gets what
     is known now. The same id with another amount or receiver is an error, and nothing is sent.
   - **To the bank:** each send has the same id, and the proxy checks before it sends again.
   - **From the bank:** the same webhook message again changes nothing, and gets the same reply.
   - **Back to the transfer service:** a result is saved only while the transfer waits for it, and a `RETURNED` only once, so a second message does nothing.
4. A try at the bank first saves "sending". It does that under the lock of the row, and only while the payment has no final
   result and nobody asked to cancel it. A result and a cancellation take the same lock, so no send leaves after them. When the payment was sent before, the try asks for the status first, and sends
   again only when the bank says that it does not have it.
5. While a copy of the proxy works on a payment, it holds a claim on the row that runs out. Two copies do not send the same
   payment, and after a crash the next one sees "sending" and asks first.
6. The answer of the bank can come in three ways: at once in the reply to the call, later through its webhook, or in the
   reply to a poll. The webhook of each bank is on the proxy, which checks its signature. All three go through the same rules.
7. The final result is saved on the row of the proxy, and Debezium and Kafka bring it to the transfer. That is the normal
   way. The polling of the transfer service is only for a message that was lost.

| The bank says | The proxy |
|---|---|
| paid | saves "paid", and that is final |
| failed | asks the bank for the status first. Only when that says "failed" too, it saves "not paid", and the hold is released. After a second or third send, "failed" can be about an earlier one. So it counts only when the status still says it 3 minutes after the last send |
| in progress, or nothing | polls every 5 minutes, and does not send again |
| it does not have the payment | in the first 3 minutes after a send: the same as in progress. Later: sends it again with the same id, up to 3 sends in all. After that it sends a [cancellation request](#cancelling-a-payment), if the setting of the bank allows it. Once the bank answers `CNCL`, it saves "not paid". No answer to that counts as nothing |

### When "not found" is trusted

Right after a send, a bank can say that it does not have a payment that it is still working on. A second send at that moment
could pay twice. So each bank has a setting: how long after a send its "not found" is not trusted. The default is **3 minutes**.
Where a bank documents a longer time, the setting takes that. The time starts again with each send.

Every retry is the same: **wait 3 minutes, check, then send.** With a bank that always says "not found":

| After | The proxy |
|---|---|
| 0 | send 1 |
| 3 minutes | checks. Not found: send 2 |
| 6 minutes | checks. Not found: send 3 |
| 9 minutes | checks. Not found: sends a cancellation request |

- **When a check says "in progress" or gets no answer,** nothing is sent. The proxy polls every 5 minutes from then on. A later
  "not found" goes on with the next row.
- **The proxy always asks before it sends again,** so it never sends twice only because an answer was missing.
- **A setting longer than the 30 minutes of the bank step** still holds. A person is told at 30 minutes, and the polling goes on.

### Cancelling a payment

A cancellation request asks the other side never to pay an id. ISO 20022 calls it a payment cancellation request. It has the
same answers in both places:

| From | To | Taken |
|---|---|---|
| Transfer service | Proxy | always, by the library, also for an id that it does not know. The proxy looks and saves the cancellation in one transaction. A `SEND` that comes later is refused |
| Proxy | Bank | when the setting of the bank says so |

| Answer | From the proxy | From the bank |
|---|---|---|
| `CNCL` | it was not sent yet, and will not be. The hold is released | the proxy saves "not paid" |
| `RJCR` | it was sent already. The transfer waits for the result | the bank will not cancel it. The polling goes on. With the reason `NOOR`, the bank never had the payment: a person is told at once |
| `PDCR`, or nothing | the job asks again | the polling goes on |

- **A bank that does not cancel what it does not know:** it can answer `RJCR` with `NOOR`. The proxy stops sending and goes on polling, and a person checks before the
  hold is released.
- **Not the same as the step `CANCEL`.** That step releases the hold in our ledger, after the payment is known as not paid.

### Rules for the result

- **The first final result wins.** A later answer that disagrees changes nothing. It is saved, with an `ERROR` log and a metric,
  and a person checks it with the bank. "In progress" never replaces a final result.
- **Why "failed" is confirmed:** if we release the money and the bank paid after all, the money is lost. "Paid" needs no
  second look, because the money is then still with us.
- **When the bank does not confirm "failed":** nothing is final. The money stays held, the polling goes on, and a person is told
  30 minutes after sending. A second alert comes 12 hours after sending.
- **Money that a bank sends back** after "paid" is not such a conflict. It is a `RETURNED`, as today, and a `SETTLED` transfer
  accepts it. That transfer waits for nothing, so no job would ask for a lost message. So the proxy keeps the return as a
  waiting step of its own, and gives it to the transfer service with the same [retry rule](#retries), until that has saved it.
- **When a bank is down,** the circuit breaker in its app opens, and payments to other banks go on. The proxy asks the breaker before it
  saves "sending". So it knows for certain which payments never left. After the 3 tries it reports those as "not paid", and
  their holds are released. They need no cancellation at the bank, and no person has to look.
- **While a person looks,** the customer sees `PENDING`, the money stays held, and a late answer is still accepted. The
  settlement report of the bank shows what was paid.
- **Every bank gets the same rule,** also one that does not promise to pay only once for an id. The check before each new send
  protects us there. **Accepted risk:** such a bank says "not found" after its time has passed, and is wrong. Then it can pay
  twice, and we have to get the second payment back. Signal: two payments for one id in the settlement report. The remedy is a
  longer time for that bank.
- **Nigeria** fines a failed transfer that is not refunded within 24 hours, when someone complains. So both alerts come well
  before that. See [dependencies.md](dependencies.md#instant-payments).

## Data

- **Ledger database:** `accounts(id, kind, currency)`, `balances`, `ledger_transactions` and `ledger_entries`, with the constraints
  they have today, and `refused_transactions(id, transfer_id, reason)`. The primary key is the ledger transaction id.
- **Transfer database:** two new columns on `transfers`. `waiting_step` is empty when nothing is waiting.
  `waiting_since` says since when, and sending a step again keeps that time. At the end, `balances` and the ledger
  tables leave.
- **Reason of our own refusal:** the existing `reason_code`, with `AM04` for too little money and `AB03` for a closed
  step. Both are in the ISO 20022 list that the project already ships.
- **Reason of a bank:** saved together with the step `CANCEL`. The reason constraint allows that. `failure` shows it once
  the transfer is `REJECTED`.
- **Route constraint:** `PENDING` and `REJECTED` are for bank transfers only today. A row that waits, or that we
  refused, can have either route.
- **Accounts:** the transfer database keeps them with their holder. The ledger has only the id and kind. No code creates
  accounts today, so the migrations and the test data fill both.
- **No data is copied**, because nothing is deployed. The switch must not go to an environment that has transfers.

## The database of the ledger

| Servers | Rule |
|---|---|
| One, as now | A backup of the whole server every day, kept away from it. When its disk is lost, so are the payments since the last backup. `synchronous_standby_names` stays empty, because with no copy to wait for every payment would hang |
| Two or more | A commit waits for a copy, with `synchronous_standby_names`. Without it, at least 5,600 payments that callers were told are recorded were gone in a test, when a copy that was behind took over. With it, and one copy, none were |

- **With only one copy,** payments stop while that copy is down. With two, `ANY 1` waits for whichever answers first.
- **Which copy takes over:** the one that is furthest ahead. With `ANY 1` the other may miss a confirmed payment. When one of the two copies cannot be
  reached, nobody knows which is ahead, so a person decides.
- **The old server is stopped first.** The lock and the checks work inside one server. Two servers that both save are two ledgers, and the same money
  could be spent in each.
- **When no copy is left after that,** `synchronous_standby_names` is emptied on the new server, or every payment hangs. Until there is a new copy, the
  payments are on one disk only.
- **Accepted risk:** the first server restarts while no copy is up. A commit that was still waiting then counts as saved, and a repeat is told so. When
  that server is lost before a copy has caught up, the payment is gone. It takes three failures in a row. Signal: a restart while no copy is connected.
- **How the writer finds the new server:** its address lists all servers, and the driver picks the one that takes writes.
- **Restoring a backup:** the ledger and the transfers go back to the same moment, so both databases are in one backup. With only the ledger back, a
  completed transfer would have no entries, and its money could be spent again. What banks paid since then is compared by hand.
- **Who does it:** whoever deploys the database, before real customers. No pull request here covers it, and the code is the same.

## What changes for the API

| Today | With this change | Why |
|---|---|---|
| After `422` for too little money, the quote can be sent again | The transfer is saved as `REJECTED` with `AM04`. Sending the quote again returns that transfer, and a new try needs a new quote | D5: the ledger remembers a refusal |
| An inside transfer is `COMPLETED` in the answer | It is `PENDING` when the ledger does not answer in time | D2 |
| `SCHEDULED` means that the money is held | It can also mean that the ledger has not answered yet | D2 |
| `REJECTED` comes only from a bank | It can also mean `AM04` or `AB03` from us, on both routes | D5, D6 |
| A bank event changes status and balance at once | They change when the consumer has recorded the step | D4 |
| Account and quote requests need one database | They answer `503` when the ledger does not answer | D1 |

## Decided while planning, open to veto

| # | Decision | Reason |
|---|---|---|
| P1 | One `Record` call does all of a step | A scheduled inside transfer releases a hold and moves the money. Two calls could stop halfway, so `pay_held` is one request |
| P2 | Debezium Server with a Kafka sink, not a Kafka Connect cluster | One process for one table |
| P3 | The account's currencies come from the ledger when a quote is made | The balance rows are the only place that has them |
| P4 | The new flow runs first on the ledger tables in the same database, one operation per pull request | Each change of behaviour is small, and the switch to the service changes no behaviour |
| P5 | The migration process comes last | It protects a deployed database. The users are then set up once, for the final tables |
| P6 | A repeat after `422` returns the rejected transfer | The API already returns the transfer as it is now for a repeated quote |
| P7 | A first step that the ledger does not have is tried again for 15 minutes, and then closed | See [manual confirm](#manual-confirm) |
| P8 | The retry rule is a module of its own from the start | The proxy needs the same rule, and two copies of it would drift apart |
| P9 | The ledger is tested on a PostgreSQL that starts without Docker | The lock and the saving statements exist only there |
| P10 | Reads get a service of their own in the contract, `LedgerReader` | The two apps then share no method that one of them cannot answer |
| P11 | At most 500 requests in a group, 10,000 in the queue, 100,000 remembered balances, and 5 connections for each reader | The first is the tested value. All are settings |

## Smaller design that was considered

Moving parts added: three apps, one database, Debezium, Kafka, two retry topics, one table and two columns.

The smallest design with a separate ledger has no Kafka and no Debezium: the scheduler looks for waiting rows and calls
again. It gives up quick repeats and quick bank events, because each waits for the next run. D4 chooses Debezium.

## Out of scope

- The bank proxy, and calling a real bank. The rules are in [Sending to a bank](#sending-to-a-bank)
- Batched bank transfers, and with them cutoffs and bank holidays
- The gateway, logins, internal tokens, and the check that a caller owns the account. Until they exist,
  `transfer-service` must not be reachable from the internet
- Encryption and access rules between our apps
- A daily comparison of the two databases, and an admin API
