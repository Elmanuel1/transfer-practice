# Decisions: the ledger as its own service

The ledger entries and the balances live in a database of their own. One internal app writes it, `ledger-service`, and one reads it, `ledger-reader`. The transfer app
says what happens to a payment. Only the ledger changes a balance, and only the ledger decides which of our own accounts
the money passes through. A customer still hears "not enough money" in the same
request, and no crash or lost reply loses money or moves it twice.

- [requirements.md](requirements.md): what the system shall do
- [dependencies.md](dependencies.md): the facts the design relies on, with their sources
- [plan.md](plan.md): the pull requests, the code they touch, and the audit
- [adr/0001-split-the-ledger.md](adr/0001-split-the-ledger.md): why, and what else was considered
- [adr/0002-one-writer.md](adr/0002-one-writer.md): why one instance writes

## Flow

```
in the request:  save transfer, waiting -> gRPC, 200 ms, one try -> save the answer -> reply
in all others:   transfers row -> PostgreSQL log -> Debezium -> Kafka -> transfer-consumer -> gRPC -> save the answer
after 5 minutes: scheduler asks the ledger what it has -> save the answer, or send the request again
```

Example: Alice sends 100 USD to Bob at another bank, with a fee of 1 USD.

1. The transfer is saved as waiting for `SEND`.
2. The ledger takes 101 USD from Alice, 100 into our account for money in transit and 1 as our fee, and answers. The transfer waits for nothing, and Alice gets `IN_PROGRESS`.
3. With 50 USD in the account, the ledger refuses, and Alice gets `422`.
4. With no answer in 200 ms, the transfer stays `PENDING`, and Alice sees `IN_PROGRESS`. The consumer repeats the same request. When the first one did arrive,
   the ledger finds it and gives the same answer.
5. The bank reports `SETTLED`. The event is saved with the request `DELIVER`, and the consumer carries it out.

## Decision summary

| # | Decision | Resolved to |
|---|---|---|
| D1 | Where balances live | With the ledger entries: one database, one transaction |
| D2 | Save or call first | Save the transfer first, then call |
| D3 | Protocol | gRPC with Protobuf, from the transfer side to the ledger only, with a deadline of 200 ms, which is a setting |
| D4 | Retries | Debezium on the `transfers` table is the only path that carries out a request again: 3 tries within 5 minutes. No outbox table, no retry while the customer waits, and gRPC retries are off |
| D5 | Repeats | A request has one answer, forever, also a refusal. The same recorded request with other amounts is an error |
| D6 | No answer in 5 minutes | The transfer is in manual confirm. A job asks the ledger what it has, and settles the transfer by that answer |
| D7 | Where the consumer runs | In its own app, `transfer-consumer`. `scheduler` acts on the clock, a consumer on messages |
| D8 | Names of requests | `PAY`, `SEND`, `DELIVER` and `RETURN`, as in the contract of the ledger. The status says whether the transfer is scheduled |
| D9 | Migrations | A container for each database, deployed separately from the apps, with a database user of its own. The apps cannot change the schema, drop or delete |
| D10 | Encryption between our apps | Not in this change, because nothing is deployed. It is required before a deployment |
| D11 | Who does the bookkeeping | The ledger. The transfer side names the sender, the receiver or the bank, the amounts and the currencies. See [bookkeeping](#bookkeeping) |
| D12 | How the ledger saves | One instance writes, and a spare waits. The writer takes the payments one batch after the other, so no payment locks a row to keep others away. The only lock says which instance is the writer, so a second one that is started by mistake cannot save. `ledger-reader` reads, in any number of instances. See [ADR 0002](adr/0002-one-writer.md) |

## Requests

A transfer can wait for one request to the ledger. The status and the request together say what is waiting and what it becomes.

| Status and request | Used when | The ledger moves the money | Becomes |
|---|---|---|---|
| `PENDING`, `PAY` | it stays inside, today | from the sender to the receiver | `COMPLETED` |
| `PENDING`, `SEND` | a bank pays it today | from the sender into transit | `IN_PROGRESS`. When it is confirmed after more than 15 minutes, or the customer cancelled, `RETURN` waits next, see [manual confirm](#manual-confirm) |
| `SCHEDULED`, `SEND` | the payment date is later | from the sender into transit | `SCHEDULED`. When the customer cancelled, `RETURN` waits next |
| `SCHEDULED`, `DELIVER` | the date came, and it stays inside | from transit to the receiver | `COMPLETED` |
| `SCHEDULED`, `RETURN` | the rate fell too far, or the customer cancelled | from transit back to the sender | `CANCELLED` |
| `IN_PROGRESS`, `DELIVER` | the bank settled | from transit to the clearing account of the bank | `SETTLED`. After an early return, `RETURN` waits next |
| `IN_PROGRESS`, `RETURN` | the bank refused, the money was confirmed too late, or the customer cancelled before that | from transit back to the sender | `REJECTED`, or `CANCELLED` when the customer cancelled |
| `SETTLED`, `RETURN` | the bank sent the money back | from the clearing account of the bank back to the sender | `RETURNED` |

- **No request:** a scheduled transfer that a bank pays becomes `IN_PROGRESS` on its day without a request, because its money waits already. The
  received amount can be of that day, and comes with `DELIVER`.
- **First request:** the first three rows of the table. Only a first request can be refused for lack of money, or closed.
- **History:** the two accounts of a ledger transaction say what it was, so no column for the request is needed.
- **Amounts:** the transfer service sends the amounts of the transfer row and its quote. A repeat asks for the same amounts,
  because the rate of the day is saved before the call.

### Bookkeeping

Double entry: each movement of money is one ledger transaction, from one account to another. It has two entries with the same
amount, a debit that is negative and a credit. An entry is never changed or deleted.

The transfer service sends one of four requests. It names no account of ours, and sends no list of entries.

| Request | Says | Does |
|---|---|---|
| `pay` | the sender, the amounts, the fee, and the customer who receives it | pays another customer at once |
| `send` | the sender, the sent amount, the fee, who will receive it, and the bank that will pay someone outside | takes the money. It waits in transit |
| `deliver` | the received amount, and the bank that paid it | gives the money in transit to the receiver |
| `return` | whether it was delivered before | gives the money back to the sender |

The ledger does not get the exchange rate: both amounts are final, and a third number could only disagree with them. The rate stays on the quote.

Alice sends 40 USD to Bob, who has an account at another bank, with a fee of 1 USD. The bank `PARTNER` pays him. The ledger records:

| Transaction | Account | Amount | Currency | Other account | Description |
|---|---|---|---|---|---|
| 101 | Alice | -40.00 | USD | Bob | Sent |
| 101 | in transit | +40.00 | USD | Alice | Received |
| 102 | Alice | -1.00 | USD | fee income | Fee |
| 102 | fee income | +1.00 | USD | Alice | Fee |
| 103 | in transit | -40.00 | USD | Bob | Sent |
| 103 | bank clearing `PARTNER` | +40.00 | USD | Alice | Received |

101 and 102 come from `send`, and 103 from `deliver`.

- **The other account** is who the money went to or came from in the end. So the statement of a customer is their entries with the names of the other
  accounts, one join, and it never shows an account of ours that the money passed through.
- **Someone outside** has an account in the ledger too, with the name, the bank and the account number. The ledger opens it the first time that someone sends them
  money, and uses it again. The name counts, so another name for the same number is another account. It stays when the payment is refused or the request is wrong.
  The details stand nowhere else, so clearing them removes the person and changes no entry. Clear them only when the payments to that person are finished: the same `send` again opens no account, so it cannot bring the details back, and gets `DIFFERENT_AMOUNTS`.
- **Our own accounts:** money in transit, fee income, exchange, and one clearing account for each bank. The currency is on each entry, and not on the account.
- **Another currency:** a transaction has one currency, so our exchange account stands between two of them. It is used when the money is delivered, or at once by `pay`.
  Each transaction also has the currency that the receiver gets, so a `deliver` in another one than `send` named is an error, and so is a repeat of `send` with another one.
- **The bank that pays someone outside** is chosen before `send`, and the ledger keeps it with the money in transit. A `deliver` that names another bank is an
  error, so a mistake of a caller cannot book the money to the wrong bank.
- **The fee** is worked out by the transfer service. It is a transaction of its own, saved together with the payment or not at all. When the payment does not
  happen, the sender gets it back. When a bank sends the money back after it was delivered, the fee stays with us.
- **What the ledger cannot check:** the rate. It takes the received amount in another currency as the transfer service says it.
- **Paid once:** a product, its id, and the two accounts make a transaction unique. Two more rules of the database say that a payment takes its money from a customer once, and
  that the money in transit leaves once. So a payment cannot be delivered and also returned, even if two writers save at once.

### A bank event while a request waits

| Waiting | Event | Answer |
|---|---|---|
| `SEND` of a `PENDING` transfer | any | `409`, and nothing changes. The bank was not asked yet |
| `SEND` of a `SCHEDULED` transfer | any | `404`, as today for a transfer that is not at a bank yet |
| `PAY` | any | `404`, as today for a transfer that stays inside |
| `DELIVER` | `RETURNED` | Saved. `DELIVER` stays, and `RETURN` follows it |
| `DELIVER`, `RETURN` | any other | The same as today once the request is done |

The check that the transfer belongs to this bank comes first. Otherwise it is `404`, as today.

### Answers of the ledger

| Answer | Meaning | The transfer |
|---|---|---|
| recorded | done now or before | moves on |
| refused | too little money, or closed before | `REJECTED` |
| error | other amounts for the same request, an unknown account, or a request that cannot follow what is recorded | keeps waiting, with an `ERROR` log and a metric |
| none | too late, or not reachable | keeps waiting, and is tried again |

An error ends the message, and no other try follows. The first message of a new transfer can still make one more call after the call in the customer's
request got an error. That is safe, because the ledger answers with the same error and changes nothing. The customer's request answers as when there is no answer.

## Retries

One rule holds for every call to another system: **try 3 times within 5 minutes, then poll every 5 minutes until there is
a final answer.**

| Phase | What happens |
|---|---|
| Try | the call is made up to 3 times, always with the same id. A bank gets its 3 sends further apart: wait, check, then send. See [when "not found" is trusted](#when-not-found-is-trusted) |
| Poll | a job asks every 5 minutes what the other side has. "In progress" and no answer mean the same: keep polling, and do not send again |
| Person | at the limit of the request, a person is told. The polling never stops because of it, so a late answer still settles the transfer |

A payment has a result, or a person has it, within about **1 hour**. Each request has its part of that:

| Request | Limit | At the limit |
|---|---|---|
| Take the money: `SEND`, `PAY`, and `DELIVER` of a scheduled transfer | 15 minutes | A first request that the ledger does not have is closed: `REJECTED`. A bank payment of today that the ledger has recorded is given back, and is then `REJECTED`. Otherwise a person |
| Give it to the proxy: `SEND_TO_BANK` | 10 minutes | A payment that was not sent yet is [cancelled](#cancelling-a-payment) at the proxy, and the money is returned. No answer: a person |
| Wait for the bank: `RESULT` | 30 minutes | A person |
| Record the result: `DELIVER`, `RETURN` | 5 minutes | A person, at the next run of the job |

- **Why the bank has the most:** a payment that was sent cannot safely be cancelled. We can only wait for the answer.
- **When it counts:** from the moment the request begins to wait. The job sees a limit at its next run, up to 5 minutes later.
- **A scheduled transfer** begins at its payment date.

The code of the rule is one module, `retries`. It has the listener, the retry topics, the limits, the job that asks, and the
metrics. An app adds only what is its own: how to make the call, and how to ask. This plan builds the requests that go to
the ledger. The proxy and the bank use the same module later.

There is one retry topic for each delay. So the topics are the limit: after the last one there is nowhere to go. Every app
that uses the module has its own topics. It gives the delays with its handler, because a bank needs longer ones.

| Try | Starts after | From |
|---|---|---|
| 1 | at once | the main topic |
| 2 | 30 seconds more | retry topic 1 |
| 3 | 3 minutes more | retry topic 2 |

- **A new transfer:** the call of the customer made try 1, so the consumer makes the other 2.
- **Total:** 3 tries in 3 minutes and 30 seconds. That leaves time for late messages within the 5 minutes.
- **Before each try** the consumer reads the row, and skips it when the request is done.
- **Age:** it leaves a first request younger than 5 seconds to the call of the customer, and the message goes to retry topic 1. It skips a
  first request older than 15 minutes, because only the job settles that one.
- **A message** has only the id and the request. Order does not matter, because the row says what to do.

## Circuit breaker

When the other side is down, calling it for every transfer only makes customers wait. So every call to another system
has a circuit breaker, also between our own apps: before the writer and the reader of the ledger now, and later before the proxy and before each bank.

| State | What happens | Changes when |
|---|---|---|
| Closed | every call is made | half of the last 20 calls got no answer: it opens |
| Open | no call is made, and that counts as no answer at once | the wait passed, 1 second for the writer of the ledger and 10 seconds for all others: it lets a few calls through |
| Half open | 3 calls are made, and the rest get no answer at once | fewer than half fail: it closes. Otherwise it opens again |

- **Only a missing answer counts as a failure.** A refusal or an error is an answer, so the other side is up.
- **An open breaker never rejects a transfer.** The customer sees `IN_PROGRESS` at once, and not after 200 ms. The tries and the
  job go on as in [retries](#retries).
- **Reads of accounts and quotes** go through it too. When it is open, they answer `503` at once.
- **The job has no breaker.** It makes one call every 5 minutes while the ledger is down, and must see when it is back.
- **Each instance of an app has its own,** in memory. After a restart a few calls are enough to open it again.
- **Why 1 second for the writer:** its spare takes over in about 0.3 seconds. A wait of 10 seconds would hold back payments long after that.
- **Settings:** the 20 calls, the half, the two waits and the 3 calls. A metric shows the state.

### When the writer changes

| What happened | The spare saves after | A payment sent in that time |
|---|---|---|
| The writer stopped, or a new version is rolled out | about 0.3 seconds, and up to 1 second more for the breaker | `IN_PROGRESS`, and done by the consumer about 30 seconds later |
| Its machine is gone | about 6 seconds. The apps stop calling it after about 12 | the same. A call that still goes to the lost machine gets no answer |

A new payment gets one try in its request, because D4 leaves every other try to the consumer. No payment is lost or done twice.

## Manual confirm

A transfer whose request has waited for 5 minutes is in manual confirm. The customer still sees `IN_PROGRESS` or `SCHEDULED`.
It needs no column, because `waiting_since` says it.

A job in `scheduler` runs every 5 minutes. It asks the ledger what it has for these requests, up to 100 in one
call with 5 seconds to answer. At an estimated 5 ms per request, a full call takes half a second.

| The ledger | First request | Later request |
|---|---|---|
| recorded it | the transfer moves on, as with any answer. A bank payment of today that is over 15 minutes old waits for `RETURN`, and becomes `REJECTED` with `AB03` | the transfer moves on |
| refused it | `REJECTED`, with the reason of the ledger | cannot happen |
| does not have it | Up to 15 minutes old: the same as a later request. Older: it closes the request, so a late call is refused from now on. `REJECTED` with `AB03` | The job saves the row again, so Debezium sends it and it gets 3 new tries |
| answers with an error | other amounts, or a request that the ledger cannot read: keeps waiting, with an `ERROR` log | other amounts: the same |
| does not answer the call | nothing changes, and the run ends | the same |
| answers the call, but not for this request | nothing changes, and the run goes on | the same |

- **Why close it:** only looking is not enough. The first call can still arrive after the look, and take money for a
  transfer that we reported as rejected. The ledger looks and closes in one transaction.
- **What the 15 minutes mean:** an outage of the ledger of about 10 minutes costs no transfers. After a longer one, the
  transfers whose first request never arrived are `REJECTED`, and their customers can send again. No money was taken.
- **Money that was taken, and is confirmed too late:** the money and the fee go back, and no bank gets the payment. The ledger does a `RETURN` once, however often it is
  asked. A payment to one of our accounts becomes `COMPLETED`, however late, because the receiver has the money. A scheduled one stays `SCHEDULED`, because it has time until its day.
- **The person:** each run starts with counting the requests that are 6 minutes past their limit, and reports the number in one `ERROR` log. So the report
  does not wait for the calls. The 6 minutes are for the job itself, which runs every 5: it asks for a request at 5 minutes for the first time, and closes a first request in
  the first run after 15. So a request that records a result counts from 11 minutes on, and one that takes money from 21. `transfer.requests.overdue` has the same count.
- **A long run:** the next run starts when this one ends. After an outage of an hour a run can take about an hour, see the
  [estimate](dependencies.md). A first request can then be closed later than after 15 minutes, which is safe. The age of the
  oldest request is a metric of its own, and does not wait for the run.
- **No end:** the job polls until there is a final answer. A request that waits long costs one more entry in a call of 100.
- **Without Redis** the job still runs, maybe in two instances at once. That is safe, because the ledger gives the same answer
  again, and an answer is saved only if the transfer still waits for that request.
- **Settings:** the delays, the 5 minutes, the limit of each request, the size and the deadline of a call, and the
  time between runs.
- **A look does not work the request out.** When the ledger has nothing for it, it says so, also when the request could not follow what is recorded. So a
  request that breaks the writer cannot break it through the look. The consumer then gets the error when it repeats the request.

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

| Request on the row of the transfer | What the consumer does | Then |
|---|---|---|
| `SEND` | asks the ledger to take the money from the sender | `SEND_TO_BANK`, or `RETURN` when it was confirmed too late |
| `SEND_TO_BANK` | gives the payment to the proxy | `RESULT`, once the proxy says `IN_PROGRESS`. While it says `PENDING`, the transfer keeps waiting for `SEND_TO_BANK` |
| `RESULT` | nothing. The job asks the proxy, in case the message with the result was lost | `DELIVER`, or `RETURN` |
| `DELIVER`, `RETURN` | tells the ledger that it was paid, or that it was not | `SETTLED`, or `REJECTED` |

`SEND_TO_BANK` follows when a bank transfer becomes `IN_PROGRESS`: after `SEND`, and on the date of a scheduled transfer.
When the money was confirmed too late, `RETURN` follows in its place, and no bank gets the payment. A result that arrives while `SEND_TO_BANK` still waits is accepted, and
replaces it: the proxy had the payment, and only its reply was lost. A `RETURNED` is then saved as an early return.

### The status of a payment

The transfer and the payment at the proxy each have a status of their own. The transfer says what happened to the money, and the proxy what happened at the bank.

| Transfer | Means | The customer sees |
|---|---|---|
| `PENDING` | the ledger was asked, and has not confirmed that it took the money | `IN_PROGRESS` |
| `IN_PROGRESS` | the ledger took the money for a bank payment, and there is no final result. It is saved once | `IN_PROGRESS` |
| `SCHEDULED` | it has a later payment date, whether or not the ledger has answered yet | `SCHEDULED` |
| `SETTLED` | the bank paid it. It can still send the money back, and the transfer is then `RETURNED` | the same |
| `COMPLETED`, `REJECTED`, `RETURNED`, `CANCELLED` | final | the same |

- **A customer never sees `PENDING`,** because the balance can be lower already when the answer of the ledger is lost. `IN_PROGRESS` is true in both cases.
- **A transfer to one of our accounts** goes from `PENDING` to `COMPLETED`. One with a later payment date is `SCHEDULED` first, also while the ledger has not answered yet.

| Proxy | Means | Can become | Transfer |
|---|---|---|---|
| `PENDING` | the proxy has the payment, and never tried the bank | `IN_PROGRESS`, or `NOT_PAID` when it is cancelled or the bank was down for all 3 tries | `IN_PROGRESS` |
| `IN_PROGRESS` | a send was saved, and may have reached the bank | `PAID`, or `NOT_PAID` once the bank has confirmed it. A second send keeps the status | `IN_PROGRESS` |
| `PAID` | final | nothing. Money that comes back is a return of its own | `SETTLED` |
| `NOT_PAID` | final | nothing | `REJECTED` |
| `CANCELLED` | final. The cancellation came first, so only the id is known. A payment with this id that comes later is refused | nothing | `REJECTED` |

- **What the transfer waits for says where the payment is.** With `SEND_TO_BANK`, the proxy has not said that it tried the bank, so the payment can still be cancelled at the limit. With `RESULT`, it has.
- **How the transfer hears of it:** the proxy saves `IN_PROGRESS` before it calls the bank, and Debezium and Kafka bring that to the transfer, as they bring the result. When that message is
  lost, a result moves the transfer on, or the `RJCR` that answers a cancellation.
- **A result can come first,** while `SEND_TO_BANK` still waits. The proxy had the payment, and only its reply was lost, so nobody asks to cancel it. The row changes once:

| The result | The transfer waits for |
|---|---|
| `PAID` | `DELIVER` |
| `RETURNED` | `RESULT`, with an early return |
| `NOT_PAID` or `CANCELLED` | `RETURN` |

- **A return shows that the bank paid.** When one reaches the proxy before "paid", the proxy saves `PAID` and the waiting return in one transaction. So a later "not found" or "failed" cannot
  send the payment again or give the money back.
- **What changes in the database.** The checks on the status, the request and the route get `IN_PROGRESS` in a migration, which is deployed before the apps. `PENDING` keeps `DELIVER` and `RETURN`
  there, because the version before still saves them, and such a row is read as in progress.

**The compiler refuses a wrong move, on both sides.** Each status is a record of a sealed type, and has only its own moves:

| Side | Type | Moves |
|---|---|---|
| Proxy | `Payment.Pending` | `send`, `cancel`, and `giveUp` when the breaker was open for all 3 tries and nothing was sent |
| Proxy | `Payment.InProgress` | `sendAgain`, `paid`, `notPaid` |
| Proxy | `Payment.Paid`, `Payment.NotPaid`, `Payment.Cancelled` | none |
| Transfer service | `FirstRequest.Send`, with the status `PENDING` | `recorded` to `InProgress`, `recordedLate` to a waiting `RETURN`, and `refused` |
| Transfer service | `BankTransfer.InProgress` | `settle`, `reject`, `returnEarly` |
| Transfer service | `BankTransfer.ReturnedEarly`, with the status `IN_PROGRESS` | `settleFirst` |

`Settled`, `Rejected` and `Returned` keep their moves.

- **The call that sends takes a `SavedSend`,** and not an `InProgress`. Only the repository gives one, after it has committed `send` or `sendAgain`. A payment that is read from its row after a crash
  has none, so it cannot be sent before the bank was asked.
- **`sendAgain` needs a `StatusCheck.NotFound`.** `notPaid` needs a `StatusCheck.Failed`, or a `Cancellation.Accepted`: the `CNCL` of the bank, in its reply or through its webhook. A reply to a send
  that says "failed" is another type, so it cannot give the money back.
- **On the transfer, only the final answer of the proxy makes an `IN_PROGRESS` transfer wait for `RETURN`,** or money that was confirmed too late and was never given to the proxy. `reject` is possible only from there, once the ledger has booked the return. A row that already waits for
  `RETURN` is trusted when it is read.

**What is checked at run time,** because only the row and the clock know it:

- A status check has the id of the payment and the number of the send that it was asked after. `sendAgain` and `notPaid` refuse it under the lock of the row when it is about another payment, or when a newer
  send is saved. So an instance that stopped for a while cannot use an old answer.
- The time in which "not found" is not trusted, and the limit of 3 sends.
- That the send is committed. The tests of the repository check that.
- A `SavedSend` runs out after a setting, 30 seconds by default. The proxy checks that directly before the call, and the deadline of the call lies within it. After that it does not send, and asks for the
  status like after a crash. The app does not start unless this time is shorter than the claim, and than the time in which "not found" is not trusted. So an instance that stopped after it saved a send does not
  send minutes later. **Accepted risk:** a pause between this check and the call. Then a bank that does not promise to pay only once for an id can pay twice.
- A message that does not fit the state of the row is refused, as today.

A `switch` over these types has no `default`, so a new state does not compile until each place handles it. That there is no `default` is a rule of the build.

**No way out yet:** a bank that never had the payment and never answers `CNCL`. The payment stays `IN_PROGRESS` and the money in transit, also when a person knows that it was not paid. The tool with which a person
settles a payment is [out of scope](#out-of-scope). A payment gets that way out together with the tool, as a third proof for `notPaid`.

### From the transfer to the bank and back

1. The next request is saved with the answer of the one before, in one row change. Debezium turns that into the message, so
   nothing writes to Kafka itself. When Kafka is down, the row is saved and the message comes later.
2. The consumer reads the payment from the row and calls the proxy. So names and account numbers do not go through Kafka.
3. The proxy is idempotent, on each side:
   - **From the transfer service:** the id of the transfer is the primary key. The same call again finds the row and gets what
     is known now. The same id with another amount or receiver is an error, and nothing is sent.
   - **To the bank:** each send has the same id, and the proxy checks before it sends again.
   - **From the bank:** the same webhook message again changes nothing, and gets the same reply.
   - **Back to the transfer service:** a result is saved only while the transfer waits for it, and a `RETURNED` only once, so a second message does nothing.
4. For a second or third send, the proxy first asks the bank for the status, and goes on only when the bank does not have the payment. For each send, it then
   saves `IN_PROGRESS` with the time, and calls the bank after the commit. It saves under the lock of the row, and only while the payment has no final result and
   nobody asked to cancel it. A result and a cancellation take the same lock, so no send is saved after them.
5. While an instance of the proxy works on a payment, it holds a claim on the row that runs out. Two instances do not send the same
   payment, and after a crash the next one sees `IN_PROGRESS` and asks first.
6. The answer of the bank can come in three ways: at once in the reply to the call, later through its webhook, or in the
   reply to a poll. The webhook of each bank is on the proxy, which checks its signature. All three go through the same rules.
7. The final result is saved on the row of the proxy, and Debezium and Kafka bring it to the transfer. That is the normal
   way. The polling of the transfer service is only for a message that was lost.

| The bank says | The proxy |
|---|---|
| paid | saves `PAID`, and that is final |
| failed | asks the bank for the status first. Only when that says "failed" too, it saves `NOT_PAID`, and the money is returned. After a second or third send, "failed" can be about an earlier one. So it counts only when the status still says it 3 minutes after the last send |
| in progress, or nothing | polls every 5 minutes, and does not send again |
| it does not have the payment | in the first 3 minutes after a send: the same as in progress. Later: sends it again with the same id, up to 3 sends in all. After that it sends a [cancellation request](#cancelling-a-payment), if the setting of the bank allows it. Once the bank answers `CNCL`, it saves `NOT_PAID`. No answer to that counts as nothing |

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
- **A setting longer than the 30 minutes for the result** still holds. A person is told at 30 minutes, and the polling goes on.

### Cancelling a payment

A cancellation request asks the other side never to pay an id. ISO 20022 calls it a payment cancellation request. It has the
same answers in both places:

| From | To | Taken |
|---|---|---|
| Transfer service | Proxy | always, by the library, also for an id that it does not know. The proxy looks and saves the cancellation in one transaction. A payment that comes later is refused |
| Proxy | Bank | when the setting of the bank says so |

| Answer | From the proxy | From the bank |
|---|---|---|
| `CNCL` | it was not sent yet, and will not be. The money is returned | the proxy saves `NOT_PAID` |
| `RJCR` | it was sent already. The transfer waits for the result | the bank will not cancel it. The polling goes on. With the reason `NOOR`, the bank never had the payment: a person is told at once |
| `PDCR`, or nothing | the job asks again | the polling goes on |

- **A bank that does not cancel what it does not know:** it can answer `RJCR` with `NOOR`. The proxy stops sending and goes on polling, and a person is told. The money
  stays in transit, see [no way out yet](#the-status-of-a-payment).
- **Not the same as the request `RETURN`.** That request gives the money back in our ledger, after the payment is known as not paid.

### Rules for the result

- **The first final result wins.** A later answer that disagrees changes nothing. It is saved, with an `ERROR` log and a metric,
  and a person checks it with the bank. "In progress" never replaces a final result.
- **Why "failed" is confirmed:** if we release the money and the bank paid after all, the money is lost. "Paid" needs no
  second look, because the money is then still with us.
- **When the bank does not confirm "failed":** nothing is final. The money stays in transit, the polling goes on, and a person is told
  30 minutes after sending. A second alert comes 12 hours after sending.
- **Money that a bank sends back** after "paid" is not such a conflict. It is a `RETURNED`, as today, and a `SETTLED` transfer
  accepts it. That transfer waits for nothing, so no job would ask for a lost message. So the proxy keeps the return as a
  waiting request of its own, and gives it to the transfer service with the same [retry rule](#retries), until that has saved it.
- **When a bank is down,** the circuit breaker in its app opens, and payments to other banks go on. The proxy asks the breaker before it
  saves the send. So it knows for certain which payments never left. After the 3 tries it reports those as `NOT_PAID`, and
  their money is returned. They need no cancellation at the bank, and no person has to look.
- **While a person looks,** the customer sees `IN_PROGRESS`. The money stays in transit, and a late answer is still accepted. The
  settlement report of the bank shows what was paid.
- **Every bank gets the same rule,** also one that does not promise to pay only once for an id. The check before each new send
  protects us there. **Accepted risk:** such a bank says "not found" after its time has passed, and is wrong. Then it can pay
  twice, and we have to get the second payment back. Signal: two payments for one id in the settlement report. The remedy is a
  longer time for that bank.
- **Nigeria** fines a failed transfer that is not refunded within 24 hours, when someone complains. So both alerts come well
  before that. See [dependencies.md](dependencies.md#instant-payments).

## Logs and metrics

Metrics say that something is wrong and how much. Logs say which payment, and why. The apps send metrics over OTLP, and write logs to the
console. Which tool shows them, and when it wakes someone, belongs to the deployment.

### Logs

| Level | Means | Used for |
|---|---|---|
| `ERROR` | a person must act | a balance changed by hand; a save that ended with an error of Java; an error of the ledger for a request; requests that only a person can settle |
| `WARN` | handled, but worse than normal | the lock or the connection is lost; a batch is saved one request at a time; the queue becomes full; a circuit breaker opens; a request that is wrong, or that breaks the writer |
| `INFO` | one line for each event of the business or change of state | recorded; refused; this instance is the writer, or the spare; shutdown; a circuit breaker closes |
| `DEBUG` | the inside | size and time of a batch, a try that got no answer, a caller that stopped waiting |

- **A change is logged once, and not each request that it hits.** While the ledger is down, there is one `WARN` when the breaker opens. The
  metrics count the calls.
- **One problem, one `ERROR`.** The app that knows what to do writes it. For a request that is wrong or breaks the writer that is the caller, so the
  ledger writes `WARN`.
- **The thread that saves writes no line for a payment.** Another thread sends the answer and writes the line, also when the caller has gone. So a slow console does not slow the saving. A repeat writes the line again.
- **The same id everywhere:** each line about a payment has the field `transfer_id`, in every app. One search shows its whole way.
- **An error is logged in full:** its message, the errors that caused it, and the stack trace. It can have amounts, balances and ids.
- **Never in a log:** names, addresses, account numbers at a bank, passwords and tokens. Both databases have names and
  account numbers, and PostgreSQL adds the row to the error of a failed `CHECK` or `NOT NULL`, and the key to that of a duplicate. So all apps set `logServerErrorDetail=false`
  for the driver, which leaves out only that detail. The message of the error stays.
- **Who may read them:** an amount alone says nothing about a person. Next to the id of a transfer it can be traced to one, so it is personal data there. Only the
  people who run the apps read the logs, and the deployment deletes them after a set time.
- **Format:** JSON in a deployment, from the setting `logging.structured.format.console=ecs` of Spring Boot, and plain text on a developer's machine. JSON
  also keeps a line break in a value from looking like a new line of the log.

### Metrics

| Metric | Kind and tags | Says |
|---|---|---|
| `grpc.server` | time, by method and status. From Spring | how many calls the writer and the reader get, how long they take, and how many fail |
| `grpc.client` | the same, from the side that calls. From Spring | what the apps see, with the network |
| `ledger.requests` | count, by call (`Record` or `Confirm`), request, outcome and reason | recorded, refused, missing, or an error, and why |
| `ledger.requests.unanswered` | count, by reason: not the writer, queue full, caller gone, not saved, failed | requests whose caller got no answer |
| `ledger.queue.size` | value now | how many wait |
| `ledger.queue.duration` | time | how long a request waited before its batch |
| `ledger.batch.size` | distribution | how many are saved together |
| `ledger.batch.failures` | count, by reason | how often a batch was not confirmed as saved. The database can have it all the same, when only its confirmation failed. After `request_failed`, `balance_changed` and `save_failed` its requests are saved one at a time. After `connection_lost`, `lock_lost` and `java_error` this instance stops being the writer, and nothing more is saved. A request that then fails alone is not counted again |
| `ledger.save.duration` | time, by result: saved, refused by a check, failed | how fast the database saves. A result refused by a check means a second writer, or a change by hand |
| `ledger.writer.active` | 1 or 0, for each instance | the sum over all instances must be 1 |
| `ledger.calls` | count, by call and result: recorded, refused, missing, error, no answer, breaker open | what each app got from the ledger |
| `ledger.breaker.open` | 1 or 0, by target | a breaker is open |
| `transfer.requests.duration` | time, by request, and whether it is the first of its transfer | from the moment a request began to wait to its final answer. The consumer and the job report it |
| `transfer.requests.oldest.age` | time, by request | the oldest request that waits, or 0 |
| `transfer.requests.overdue` | value now, by request | requests that only a person can settle, see [manual confirm](#manual-confirm) |
| `transfer.requests.exhausted` | count, by request | messages whose last try got no answer |

Spring also sends the metrics of the JVM, of the connection pool of each app that has one, of Kafka consumers, and how long the app has run. `jobs` already
sends `job.turns` and `job.failures`.

- **Names and units** follow OpenTelemetry: lower case with dots, no unit in the name, times in seconds. The metrics that Spring sends keep its names.
- **Times are sent as a histogram** with limits at 5, 10, 25, 50, 100, 200 and 500 milliseconds and 1, 2, 5, 10, 60 and 300 seconds. So the slowest 1% can be shown over
  all instances, and the share of answers within 200 ms is exact. An average would hide the slow ones.
- **Failed calls have a time of their own,** because a fast failure would make the ledger look fast.
- **Tags have few values,** which are known in advance. An id of a transfer or an account is never one: each new value is a new series to store. Ids
  are in the logs.
- **The oldest and the overdue requests are read from the database at each export,** by every instance of the scheduler. So an instance that no longer runs the job does not keep
  an old number. The dashboard takes the highest.
- **Sent every 10 seconds** by the ledger apps, because the other instance takes over within seconds. The other apps send once a minute.
- **Counters start at zero** when the app starts, so "none" and "not sent" differ.
- **Each instance says who it is,** with the name of the app and an id of the instance.

### The dashboard

One page, from what a customer sees down to the cause. Each row shows a signal, and when to look.

| Row | Shows | Look when |
|---|---|---|
| Customers | share of `ledger.calls` that got an answer, from `transfer-service` and for the call `Record` | under 99.9% over an hour |
| | share of `transfer.requests.duration` within 1 minute for first requests, and within 10 seconds for the others | under 99.9% over an hour |
| | `transfer.requests.overdue` | above 0: a person must act |
| | `transfer.requests.oldest.age` | over 5 minutes |
| | `job.turns` of manual confirm that ran, its calls, and `job.failures` | no turn and no `Confirm` call in 15 minutes, any failure, or no data. A turn without Redis counts too, and a long run has no new turn but makes calls. Without the scheduler, the two rows above are empty |
| Ledger, traffic | `ledger.requests` a second, by outcome | the share of refusals or errors jumps |
| Ledger, errors | outcome "error" of `ledger.requests` | above 0: the app that calls is wrong. When `ledger.batch.failures` counts a `java_error` at the same time, the writer failed, and not the app that calls |
| | `ledger.requests.unanswered`, by reason | goes on for more than 1 minute |
| Ledger, time | `grpc.server` of the methods of the ledger, the middle and the slowest 1%. The health watch stays open for hours, so it is left out | the slowest 1% is over 200 ms |
| Ledger, how full | `ledger.queue.size` and `ledger.queue.duration` | the wait is over 100 ms, half of the deadline |
| The writer | sum of `ledger.writer.active` over the instances that still report | 0 for more than 1 minute, or no data. Over 1 for more than 5 minutes: a killed instance can still show its last value before that |
| | restarts of containers, from Kubernetes, both instances together. A rollout makes new containers, so it does not count | 2 in 10 minutes: a request may break it |
| | `ledger.save.duration`, refused by a check | above 0 |
| | `ledger.batch.failures` as a share of all batches, by reason. `ledger.batch.size` counts each batch once, also one that fails, and not the requests that are then saved alone | over 1% over an hour. With the reason `balance_changed`: above 0 |
| Reader | `grpc.server` of the reader, and connections in use | the slowest 1% is over 200 ms, or all 5 are in use |
| Around it | the standby, when there is one: connected, and how far behind | not connected: payments wait |
| | lag of Debezium and of the consumer, size of the kept log, free disk of the database | the lag grows for 5 minutes, or the disk is 80% full |

- **What should wake a person** is the part "Customers", a writer that is missing, and a standby that payments wait for. The rest explains why.
- **The numbers are first guesses.** They are set again after the first weeks of real traffic.
- **The database, Kafka and Debezium** are not our apps. Whoever runs them sends their metrics.

## Data

- **Ledger database:** `accounts` with the details of the people outside, `balances` of the customers, `ledger_transactions`, `ledger_entries`
  and `refused_payments`. The balance of an account of ours is the sum of its entries.
- **Transfer database:** two new columns on `transfers`. `waiting_for` is empty when nothing is waiting.
  `waiting_since` says since when, and sending a request again keeps that time. At the end, `balances` and the ledger
  tables leave.
- **Reason of our own refusal:** the existing `reason_code`, with `AM04` for too little money and `AB03` for a closed
  request, or for money that was confirmed too late. The second is saved together with `RETURN`. Both are in the ISO 20022 list that the project already ships.
- **Reason of a bank:** saved together with the request `RETURN`. The reason constraint allows that, but not for a scheduled transfer, which was not at a
  bank yet. `failure` shows it once the transfer is `REJECTED`.
- **An early return is not forgotten:** a transfer that is `SETTLED` with `return_received` must wait for `RETURN`. Otherwise nothing would give the money
  back to the sender.
- **Route constraint:** what a row waits for says its route, as in the table of [requests](#requests): `PAY` is inside, a scheduled `DELIVER` too, and
  the other requests of a `PENDING`, `IN_PROGRESS` or `SETTLED` transfer are for a bank. A scheduled `SEND` or `RETURN` can have either route, and so can a payment that
  we refused, with `AM04` or `AB03`.
- **Accounts:** the transfer database keeps them with their holder. The ledger has the id, the kind and the name for a statement. No code creates
  the accounts of customers today, so the migrations and the test data fill both.
- **No data is copied**, because nothing is deployed. The switch must not go to an environment that has transfers.

## The database of the ledger

| Servers | Rule |
|---|---|
| One, as now | A backup of the whole server every day, kept away from it. When its disk is lost, so are the payments since the last backup. `synchronous_standby_names` stays empty, because with no standby to wait for every payment would hang |
| Two or more | A commit waits for a standby, with `synchronous_standby_names`. Without it, at least 5,600 payments that callers were told are recorded were gone in a test, when a standby that was behind took over. With it, and one standby, none were |

- **With only one standby,** payments stop while that standby is down. With two, `ANY 1` waits for whichever answers first.
- **Which standby takes over:** the one that is furthest ahead. With `ANY 1` the other may miss a confirmed payment. When one of the two standbys cannot be
  reached, nobody knows which is ahead, so a person decides.
- **The old server is stopped first.** The lock and the checks work inside one server. Two servers that both save are two ledgers, and the same money
  could be spent in each.
- **When no standby is left after that,** `synchronous_standby_names` is emptied on the new server, or every payment hangs. Until there is a new standby, the
  payments are on one disk only.
- **A repeat waits too.** When the server restarts, a commit that was still waiting for the standby counts as saved. Reading it does not wait. So a batch that only
  answers what was saved before writes a small mark to the log of the database, and its commit waits for the standby. `Record` and `Confirm` never tell a caller of a
  payment that only one server has.
- **A writer that is cut off while it waits** keeps its lock until the standby answers, because PostgreSQL does not look for its client in that time. So no other instance can write
  until then. No payment could be saved anyway.
- **Accepted risk:** the reader shows a payment that only one server has, after such a restart. No request of a transfer uses what the reader shows.
- **The wait does not depend on a default.** The writer sets `synchronous_commit` to `on` for its own connection.
- **When someone cancels the wait,** PostgreSQL gives a warning with the commit. The writer then answers `UNAVAILABLE`, and the repeat waits.
- **Never while a commit waits:** an empty `synchronous_standby_names`. It ends the wait without a warning, and the caller is told that the payment is
  recorded. The setting is emptied only on a server that has just taken over.
- **How the writer finds the new server:** its address lists all servers, and the driver picks the one that takes writes.
- **Switching to or from a version of the ledger without the writer lock:** the two versions never run at the same time, because the older one does not
  ask for the lock, and both could save a first payment of one transfer. All instances of the old version are stopped first, and the new one starts when
  `pg_stat_activity` shows no connection of theirs. So this deployment is a stop and a start, and not a rolling update.
- **Going back to such a version, with two or more servers:** it answers a repeat without waiting for the standby. So it starts only after the standby has
  everything: with all instances stopped, `flush_lsn` of the standby in `pg_stat_replication` has reached `pg_current_wal_lsn()`.
- **Restoring a backup:** the ledger and the transfers go back to the same moment, so both databases are in one backup. With only the ledger back, a
  completed transfer would have no entries, and its money could be spent again. What banks paid since then is compared by hand.
- **Who does it:** whoever deploys the database, before real customers. No pull request here covers it, and the code is the same.

## What changes for the API

| Today | With this change | Why |
|---|---|---|
| After `422` for too little money, the quote can be sent again | The transfer is saved as `REJECTED` with `AM04`. Sending the quote again returns that transfer, and a new try needs a new quote | D5: the ledger remembers a refusal |
| An inside transfer is `COMPLETED` in the answer | It is `IN_PROGRESS` when the ledger does not answer in time | D2 |
| A transfer through a bank is `PENDING` until the bank reports | It is `IN_PROGRESS`. `PENDING` is not shown any more | [the status](#the-status-of-a-payment) |
| A bank payment goes on however late the ledger answers | It is `REJECTED` with `AB03` when its money is confirmed after more than 15 minutes, and the money and the fee come back | [manual confirm](#manual-confirm) |
| `SCHEDULED` means that the money is taken | It can also mean that the ledger has not answered yet | D2 |
| `REJECTED` comes only from a bank | It can also mean `AM04` or `AB03` from us, on both routes | D5, D6 |
| A bank event changes status and balance at once | They change when the consumer has recorded the request | D4 |
| `GET /accounts/{id}/ledger` shows a payment and its fee as one amount, once the payment is final | It shows them as two entries as soon as the payment is sent, each with its description. When the payment does not happen, two more entries give both back. The list still has every entry. The starting balance and the entries add up to `availableBalance`, and no longer to `postedBalance` | The ledger never changes an entry, and the fee is a transaction of its own |
| Account and quote requests need one database | They answer `503` when the ledger does not answer | D1 |

## Decided while planning, open to veto

| # | Decision | Reason |
|---|---|---|
| P1 | One `Record` call does all of a request | A payment and its fee are two transactions. Two calls could stop halfway |
| P2 | Debezium Server with a Kafka sink, not a Kafka Connect cluster | One process for one table |
| P3 | The account's currencies come from the ledger when a quote is made | The balance rows are the only place that has them |
| P4 | The new flow runs first on the ledger tables in the same database, one operation per pull request | Each change of behaviour is small. The switch then changes what the account API lists, and the answers when the ledger is late or down: a transfer that is shown as `IN_PROGRESS` or `SCHEDULED`, and `503` for accounts and quotes |
| P5 | The limits on locks and connections of the database users come last | They are then set once, for the final tables and apps |
| P6 | A repeat after `422` returns the rejected transfer | The API already returns the transfer as it is now for a repeated quote |
| P7 | A first request that the ledger does not have is tried again for 15 minutes, and then closed | See [manual confirm](#manual-confirm) |
| P8 | The retry rule is a module of its own from the start | The proxy needs the same rule, and two copies of it would drift apart |
| P9 | All tests with a database use a PostgreSQL in Docker | The lock, the saving statements and the publication exist only there |
| P10 | Reads get a service of their own in the contract, `LedgerReader` | The two apps then share no method that one of them cannot answer |
| P11 | At most 500 requests in a batch, 10,000 in the queue, 100,000 cached balances, 5 connections for each reader, and 50 for all of them | The first is the tested value. The connections of the readers are a setting |
| P12 | No traces yet, so no new library. The id of the transfer joins the logs of all apps | One call goes through two of our apps. Spring can add traces later without a change in the code |
| P13 | A column says what a transfer waits for: `waiting_for`, with `waiting_since` | It reads as a sentence, and also fits the result of a bank later |
| P14 | A payment is closed also when its sender has no balance | The refusal names no account. Otherwise such a transfer would wait for ever |
| P15 | Entries come in pages, without a period | A stream holds a connection for as long as its caller reads. No app asks for a period |
| P16 | Debezium may lose its place, so that it does not fill the disk | A full disk stops every payment. What was missed is found by manual confirm |
| P17 | The load tests and the tests with Kafka and Debezium run in CI | They need more than a developer's machine should run |
| P18 | `GET /accounts/{id}` keeps `availableBalance` and `postedBalance`. The ledger stores the available one. The reader works out the posted one: the available one, plus the money and the fee of each payment that is sent, and neither delivered nor given back | The API stays as it is, and needs no new column. Both come from one statement, so they always fit together. That statement reads all entries of the account, so it runs only for a caller that asks for the posted balance. A quote does not, so an account with very many entries can still pay. Signal: the duration of `FindBalances` |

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
- A daily comparison of the two databases, a regular check that the books agree, an admin API, and a tool with which a person settles a payment
