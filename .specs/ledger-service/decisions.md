# Decisions: the ledger as its own service

The ledger entries and the balances live in `ledger-service`, an internal app with its own database. The transfer app
says what should happen, and only the ledger changes a balance. A customer still hears "not enough money" in the same
request, and no crash or lost reply loses money or moves it twice.

- [requirements.md](requirements.md): what the system shall do
- [dependencies.md](dependencies.md): the facts the design relies on, with their sources
- [plan.md](plan.md): the pull requests, the code they touch, and the audit
- [adr/0001-split-the-ledger.md](adr/0001-split-the-ledger.md): why, and what else was considered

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
| D4 | Retries | Debezium on the `transfers` table is the only path that carries out a step again: 5 tries within 5 minutes. No outbox table, no retry in the request, and gRPC retries are off |
| D5 | Repeats | A step has one answer, forever, also a refusal. The same step with other amounts is an error |
| D6 | No answer in 5 minutes | The transfer is in manual confirm. A job asks the ledger what it has, and settles the transfer by that answer |
| D7 | Where the consumer runs | In its own app, `transfer-consumer`. `scheduler` acts on the clock, a consumer on messages |
| D8 | Names of steps | The ledger movement. The status says whether the transfer is scheduled |
| D9 | Migrations | Their own process and database user. The apps cannot change the schema, drop or delete |
| D10 | Encryption between our apps | Not in this change, because nothing is deployed. It is required before a deployment |

## Steps

The status and the step together say what is waiting and what it becomes. Transfer 7 is the example.

| Status and step | Used when | Ledger transactions | Becomes |
|---|---|---|---|
| `PENDING`, `HOLD` | a bank sends it today | `7:HOLD` | `PENDING` |
| `PENDING`, `MOVE` | it stays inside, today | `7:MOVE` | `COMPLETED` |
| `SCHEDULED`, `HOLD` | the payment date is later | `7:HOLD` | `SCHEDULED` |
| `SCHEDULED`, `MOVE` | the date came, and it stays inside | `7:CANCEL`, `7:MOVE` | `COMPLETED` |
| `SCHEDULED`, `HOLD_PAYOUT` | the date came, and a bank sends it at the rate of the day | `7:HOLD:EUR` | `PENDING` |
| `SCHEDULED`, `CANCEL` | the rate fell too far | `7:CANCEL` | `CANCELLED` |
| `PENDING`, `POST` | the bank settled | `7:POST` | `SETTLED`. After an early return, `REVERSE` waits next |
| `PENDING`, `CANCEL` | the bank refused | `7:CANCEL` | `REJECTED` |
| `SETTLED`, `REVERSE` | the bank sent the money back | `7:REVERSE` | `RETURNED` |

- **Two currencies:** there is one ledger transaction for each, such as `7:POST` and `7:POST:EUR`. A step records all of
  them or none. A hold at the rate of a later day has only the sender's currency at first.
- **No step:** a scheduled bank transfer with a fixed price has both currencies held from the start. On its day it becomes
  `PENDING` without a step.
- **First step:** the first three rows of the table. Only a first step can be refused for lack of money, or closed.
- **History:** the id of a ledger transaction says what it was, so no column for the step is needed.
- **Amounts:** worked out from the transfer row and its quote, by the existing `TransferMovement`. A repeat asks for the
  same amounts, because the rate of the day is saved before the call.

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
| error | other amounts for the same step, or an unknown account | keeps waiting, with an `ERROR` log and a metric |
| none | too late, or not reachable | keeps waiting, and is tried again |

An error ends the message, and no other try follows. The customer's request answers as when there is no answer.

## Retries

There is one retry topic for each delay. So the topics are the limit: after the last one there is nowhere to go.

| Try | Starts after | From |
|---|---|---|
| 1 | at once | the main topic |
| 2 | 10 seconds more | retry topic 1 |
| 3 | 30 seconds more | retry topic 2 |
| 4 | 1 minute more | retry topic 3 |
| 5 | 2 minutes more | retry topic 4 |

- **A new transfer:** its request made try 1, so the consumer makes the other 4.
- **Total:** 5 tries in 3 minutes and 40 seconds. That leaves time for late messages within the 5 minutes.
- **Before each try** the consumer reads the row, and skips it when the step is done.
- **Age:** it leaves a first step younger than 5 seconds to its request, and the message goes to retry topic 1. It skips a
  first step older than 5 minutes, because only the job settles that one.
- **A message** has only the id and the step. Order does not matter, because the row says what to do.

## Manual confirm

A transfer whose step has waited for 5 minutes is in manual confirm. The customer still sees `PENDING` or `SCHEDULED`.
It needs no column, because `ledger_step_since` says it.

A job in `scheduler` runs every 5 minutes. It asks the ledger what it has for these steps, up to 100 in one
call with 5 seconds to answer. At an estimated 5 ms per step, a full call takes half a second.

| The ledger | First step | Later step |
|---|---|---|
| recorded it | the transfer moves on, as with any answer | the same |
| refused it | `REJECTED`, with the reason of the ledger | cannot happen |
| does not have it | It closes the step: a late call is refused from now on. `REJECTED` with `AB03` | The job saves the row again, so Debezium sends it and it gets 5 new tries |
| answers with an error: other amounts, or an unknown account | keeps waiting, with an `ERROR` log | the same |
| does not answer | nothing changes, and the run ends | the same |

- **Why close it:** only looking is not enough. The first call can still arrive after the look, and hold money for a
  transfer that we reported as rejected. The ledger looks and closes in one transaction.
- **Why not hold it then:** the payment would leave later than the customer expects. Nothing is held, so they can send a new
  one.
- **Limit:** the job asks for up to 24 hours after the step began to wait. That is at most 288 runs. After that a person
  must act: each run counts the older ones, and reports the number in one `ERROR` log and a metric. To let the job settle older ones, the person raises the limit.
- **Without Redis** the job still runs, maybe in two copies at once. That is safe, because the ledger gives the same answer
  again, and an answer is saved only if the transfer still waits for that step.
- **Settings:** the delays, the 5 minutes, the size and the deadline of a call, the time between runs and the 24 hours.

## Sending to a bank

No bank is called yet. These rules are for the bank connection, and no pull request of this plan builds them.

1. Payments go by an instant system, one at a time and at any time. Batched transfers are out of scope, so there is no
   cutoff.
2. A payment is sent only when its hold is recorded. One in manual confirm is not sent.
3. "Sending" and its time are saved before the bank is called, while the transfer is locked. So "held, not sent" is
   certain, and two servers cannot send the same payment.
4. A payment without an answer is not simply sent again, because the bank may have paid it. The bank is asked for the
   status after 1, 5, 15, 30 and 60 minutes.
5. After the last question a person takes over. The customer still sees `PENDING`, the money stays held, and a late answer
   of the bank is still accepted. A second alert comes 12 hours after sending.
6. The person settles it by what the bank says. When the bank says nothing, its settlement report shows what was paid.

| The bank says | The transfer |
|---|---|
| paid | `SETTLED` |
| refused or failed | `REJECTED`, and the hold is released |
| it does not have the payment | sent again with the same id, or cancelled and the hold released |

The times are settings, and starting values. Nigeria fines a failed transfer that is not refunded within 24 hours, when
someone complains. So both alerts come well before that. See [dependencies.md](dependencies.md#instant-payments).

## Data

- **Ledger database:** `accounts(id, kind)`, `balances`, `ledger_transactions` and `ledger_entries`, with the constraints
  they have today, and `refused_transactions(id, transfer_id, reason)`. The primary key is the ledger transaction id.
- **Transfer database:** two new columns on `transfers`. `ledger_step` is empty when nothing is waiting.
  `ledger_step_since` says since when, and sending a step again keeps that time. At the end, `balances` and the ledger
  tables leave.
- **Reason of our own refusal:** the existing `reason_code`, with `AM04` for too little money and `AB03` for a closed
  step. Both are in the ISO 20022 list that the project already ships.
- **Reason of a bank:** saved together with the step `CANCEL`. The reason constraint allows that. `failure` shows it once
  the transfer is `REJECTED`.
- **Route constraint:** `PENDING` and `REJECTED` are for bank transfers only today. A row that waits, or that we
  refused, can have either route.
- **Accounts:** the transfer database keeps them with their holder. The ledger has only the id and kind. No code creates
  accounts today, so the migrations and the test data fill both.
- **No data is copied**, because nothing is deployed.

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
| P1 | One `Record` call has all ledger transactions of a step | A scheduled inside transfer releases a hold and moves the money. Two calls could stop halfway |
| P2 | Debezium Server with a Kafka sink, not a Kafka Connect cluster | One process for one table |
| P3 | The account's currencies come from the ledger when a quote is made | The balance rows are the only place that has them |
| P4 | The new flow runs first on the ledger tables in the same database, one operation per pull request | Each change of behaviour is small, and the switch to the service changes no behaviour |
| P5 | The migration process comes last | It protects a deployed database. The users are then set up once, for the final tables |
| P6 | A repeat after `422` returns the rejected transfer | The API already returns the transfer as it is now for a repeated quote |
| P7 | A first step that the ledger does not have after 5 minutes is closed, not held | See [manual confirm](#manual-confirm) |

## Smaller design that was considered

Moving parts added: two apps, one database, Debezium, Kafka, four retry topics, one table and two columns.

The smallest design with a separate ledger has no Kafka and no Debezium: the scheduler looks for waiting rows and calls
again. It gives up quick repeats and quick bank events, because each waits for the next run. D4 chooses Debezium.

## Out of scope

- Calling a real bank. Its rules are in [Sending to a bank](#sending-to-a-bank)
- Batched bank transfers, and with them cutoffs and bank holidays
- The gateway, logins, internal tokens, and the check that a caller owns the account. Until they exist,
  `transfer-service` must not be reachable from the internet
- Encryption and access rules between our apps
- A daily comparison of the two databases, and an admin API
