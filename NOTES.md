# Transfers: notes

## How to run and test

```bash
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/transfers
export SPRING_DATASOURCE_USERNAME=... SPRING_DATASOURCE_PASSWORD=...
./gradlew :transfer-service:bootRun                    # http://localhost:8080
SERVER_PORT=9090 ./gradlew :transfer-service:bootRun   # another port
./gradlew :scheduler:bootRun                           # sends scheduled transfers on their day
RETRIES_TOPICS_COPIES=1 RETRIES_TOPICS_MINCOPIESINSYNC=1 \
  ./gradlew :transfer-consumer:bootRun                 # carries out what transfers wait for, here with one Kafka broker
./gradlew :exchange-rates:bootRun                      # fetches the exchange rates every minute
./gradlew test                                         # tests and architecture rules
./gradlew build                                        # everything the pre-commit hook checks
```

The database is PostgreSQL. Without its address no app starts. The migrations in `flyway/transfers` create the schema and our
own accounts for bank clearing, fees and exchange, but no customers. No request creates a customer: insert a row in
`users`, one in `accounts`, and one in `balances` for each currency, as `core/src/testFixtures/resources/db/testdata` does for the tests.

The tests start a PostgreSQL 17 in Docker with [Testcontainers](https://java.testcontainers.org). So Docker has to run. Each module
has a container of its own, with at most 512 MB of memory, and it is removed when the tests end. Each transfer app
that a test starts has a database of its own in it, except in `PermissionsSpec`. No test uses the database in
`SPRING_DATASOURCE_URL`. The tests of `cache`, `jobs` and `exchange-rates` that need a real Redis start one the
same way, with at most 128 MB.

The fee share and the life of a quote are in `core/src/main/resources/core.properties`. The exchange rates are in
`exchange-rates.properties`. The `exchange-rates` app reads it when it starts and then every minute (`exchange-rates.fetch-every`), so an edit counts without a restart. It
must run before the first quote between two currencies.

`SPRING_DATA_REDIS_URL` is the address of Redis, `redis://localhost:6379` without it. `MANAGEMENT_OTLP_METRICS_EXPORT_URL` is
where the metrics go, `http://localhost:4318/v1/metrics` without it. The tests need neither.

`SPRING_KAFKA_BOOTSTRAP_SERVERS` is the address of Kafka, `localhost:9092` without it. Only `transfer-consumer` needs it, and it does not
start without Kafka. It makes its topics with 3 copies. A Kafka with one broker can only have 1, so the command above asks for that.

## Plan

**Requirements**

| Id | Requirement | Source |
|---|---|---|
| R1 | A transfer to someone outside is `PENDING`; it lowers available by the amount and the fee, not posted | asked |
| R2 | A key belongs to one account: the same body returns the first quote, another body is `422`, also when it only leaves out or adds a field, and a copy at the same moment can get `409` and is sent again; another account can use the same key | asked |
| R3 | `400` missing key or invalid body, `404` unknown account, `422` wrong currency, or too little available for the transfer | asked |
| R4 | `GET /transfers/{id}`, `GET /quotes/{id}` and `GET /accounts/{id}`, or `404` | asked |
| R5 | `SETTLED` lowers posted, `REJECTED` releases the hold, `RETURNED` credits the money again | asked |
| R6 | A repeated `eventId` is `200` and changes nothing | asked |
| R7 | `RETURNED` before `SETTLED` is `200` and takes effect once `SETTLED` arrives | asked |
| R8 | `409` for an event that can never apply, or that comes before the money of a payment of today is held, `404` for an unknown transfer | asked |
| R9 | Ledger lists changes to posted, newest first; starting balance plus entries equals posted | asked |
| R10 | R1 to R9 and R15 to R17 hold when requests arrive at the same moment | asked |
| R11 | Data survives a restart, also a killed process | asked, the kill is assumed |
| R12 | A key whose quote request failed is free: a retry runs again. A transfer that was refused for too little money stays `REJECTED` with `AM04`, and a new try needs a new quote | assumed |
| R13 | A new `eventId` that repeats a past step (a second `SETTLED`) can never apply: `409` | assumed |
| R14 | After an early `RETURNED`, only `SETTLED` can follow; `REJECTED` is `409` | assumed |
| R15 | `POST /quotes` gives the fee, the rate and the received amount, and moves no money | asked |
| R16 | `POST /transfers` with a quote id works once per quote, at the quoted price: inside the money moves, through a bank it is held; an expired quote is `409` | asked |
| R17 | The fee share is a setting; the exchange rate comes from its own service, which has its own app. The provider is a file here | asked |
| R19 | The fee is rounded up and the received amount down. A bank's return keeps the fee and uses the rate of the transfer; a rejection gives the fee back | assumed |
| R20 | Each bank sends its own format, mapped to one `BankEvent`; an event id is unique within its bank, and one used for another transfer or type is `409` | asked |
| R21 | A transfer keeps the bank of its account; a report from another bank is `404` and changes nothing | asked |
| R22 | One request for every transfer; the service picks the route from the kind of counterparty. An unknown account id is `404`, never sent to a bank | asked |
| R23 | Someone outside can receive another currency than the sender sends | asked |
| R24 | Someone outside has a name, an account number and a bank (BIC); a transfer can carry a message of 140 characters | asked |
| R25 | A user has a name and an address, and can have several accounts. Each account has one user | asked |
| R26 | A rejection or return keeps the bank's ISO 20022 reason code, and the API explains it; an unknown code does not stop the event | asked, the unknown code is assumed |
| R27 | A transfer id is a version 4 UUID, the format of the ISO 20022 tracking id (UETR) | asked |
| R28 | A later payment date holds the money at once and sends it once on the day, at the quoted price; without a date it leaves today | asked, the hold and the limit of 30 days, a setting, are assumed |
| R29 | A limit in percent on a fall of the rate, per transfer or as a setting: a later payment is then sent at the rate of the moment it is sent, or cancelled when that fell by more | asked, cancelling and counting only a fall are assumed |
| R30 | A quote is a resource of its own: it never changes, and stays readable next to the rate that was used | asked |
| R31 | An account holds one balance per currency. Money moves between them at a quoted rate; the wrong balance is never used | asked |

**Quote, then transfer**: a quote says what the customer asked for and what it costs. It has its own table and
endpoint, and moves no money. Sending its id creates the transfer. `Counterparty` is our own account or someone
outside, which decides the route, and the quote keeps the bank, or none. `Transfer.start` follows it: inside, the money
moves at once; outside, it is held until the bank reports. A later payment date holds it first on both routes. The
caller sends the same two requests for both.

**Modules**: `ledger-model` has what an amount, a balance and a ledger transaction are, and `database` opens a transaction.
`core` uses both, and has the rules, the services and the repositories. `ledger-client` calls the ledger
service, and `LedgerRequestMapper` in `core` says what a waiting transfer asks it. No app calls it yet. Four apps are built from `core`. `transfer-service` answers
customers and banks. `scheduler` sends what is due, so a busy API does not slow it down, and each can have its own
number of copies. `transfer-consumer` carries out what a transfer waits for, when a message says that it waits. `exchange-rates` fetches the rates, so a slow provider never holds up a quote. It
starts only the parts of `core` for exchange rates. They share one PostgreSQL, because a transfer, its balances and its ledger entries must be saved
together. No app has Flyway: a container for each database runs its migrations, and is deployed separately from the apps. So the database user of an app
cannot change a table.

**Structure**: a folder per layer, and in it a folder per entity: `account`, `accountbalance`, `ledger`, `quote`, `transfer` and
`exchangerate`. `models`
and `apis` also have `bankevent`, for the banks' formats. Architecture tests fail the build when a class is anywhere
else, so `services.ledger` is the only place for `LedgerService`. One transaction still spans several entities (R5, R9,
R10); the services pass its `tx` along.

- `models`: a `Quote` is a `TransferOrder`, what the customer asked for, with its `Price`. It knows nothing of
  transfers. A `Transfer` points at its quote and is a `ScheduledTransfer`, a `CancelledTransfer`, a `BankTransfer`,
  a `CompletedTransfer` or a `WaitingTransfer`, which has asked the ledger service and has no answer yet. Each state is a type, and owns the moves that
  are legal from it. `LedgerTransaction`
  is one balanced movement of money, and `AccountBalance.afterAll` owns the balance rules: what each movement does to posted and
  held. An `Account` knows which currencies it holds, and has one `AccountBalance` for each. `TransferOutcome` is the result of a step: the transfer and its
  ledger transactions. `TransferMovement` has the ledger entries of every step.
  `QuoteRow` and `TransferRow` are the flat rows.
- `services`: `QuoteService` prices an order at the rate of the moment and saves the quote. `TransferService` creates
  transfers from quotes and sends the scheduled ones, and `BankEventService` saves what a bank reports, and what the transfer asks the ledger because of it. `LedgerService`
  records each movement together with the new balance, and `AccountService` reads accounts, and `AccountBalanceService`
  reads, locks and saves their balances. Each uses only its own repository, and only `LedgerService` changes a balance. Each is an interface with one hidden `Impl`. Architecture
  tests require that, and exactly one repository per service.
- `repositories`: one interface per entity, with its SQL in a hidden `Impl`. A ledger transaction and its entries are
  one entity. A balance is not part of its account: it is locked and changed on its own.
  A transfer is read together with its quote, with a join, because it means nothing without it.
- `clients`: what we ask of others, behind an interface. `ExchangeRateCache` keeps copies of the rates in
  Redis, with the `cache` module. In `exchange-rates`, `ExchangeRateProvider` fetches them; `FileExchangeRateProvider` reads a file, and a real
  provider replaces only that class.
- `apis`: controllers and their request and response types. Each bank has one `BankEventRequest`, which turns its
  format into our `BankEvent`. Nothing behind the controller knows which formats exist.
- `config`: the settings, checked when an app starts, the ISO reason codes, read once at the start, and the shared
  check of the `Idempotency-Key` header.
- `database`: opens a database transaction, and gives out the `DbTransaction` that proves one is open.
- `exception`: one class per failure, and the handler that maps them to HTTP.
- Next likely requirement, a new event type: one enum value, a `switch` case the compiler demands for each state that
  accepts events, and one method on the state it is legal from. A new kind of movement also needs a
  `WaitingTransfer` that records it, a `LedgerRequest` with its case in `TransferRow.toTransfer`, a `LedgerTransactionKind`, a case in
  `AccountBalance.afterAll`, and a migration for the checks on `waiting_for` and `kind`.

**Model**: `users(id, name + address)`, `accounts(id, kind, user_id, bank, currency)`, `balances(account_id + currency primary key,
starting_balance, posted_balance, held_amount)`, `quotes(id, account_id + idempotency_key unique, amount, currency,
receiver_account_id, or receiver_name + account number and bank, received_currency, payment_date, max_rate_change_percent, message, omitted_fields, bank,
fee, exchange_rate, received_amount, expires_at)`, `transfers(id, quote_id unique, status, return_received,
reason_code, exchange_rate, received_amount, waiting_for, waiting_since)`, `bank_events(bank + event_id primary key)`,
`ledger_transactions(id, transfer_id, kind, resolves_id)`,
`ledger_entries(id, ledger_transaction_id, account_id, amount, currency)`,
`exchange_rates(id, from_currency, to_currency, rate, published_at, fetched_at)`. `waiting_for` is the request to the ledger service that has no answer yet. `transfer-service` saves each new transfer as waiting, and then moves its money. When that fails, `transfer-consumer` carries it out. A bank event fills the column with `DELIVER` or `RETURN`, and `transfer-consumer` always carries that out. So does the payment date of a scheduled transfer, unless a bank gets it. It then empties the column, or fills in the `RETURN` that follows when the bank sent the money back early. The publication `waiting_transfers` says which transfer changed and what it waits for, and nothing else of it. An empty `bank` means that the money stays
inside. `omitted_fields` names which of the received currency, the payment date and the rate limit the customer did not send, because their columns can have what we filled in. The rate and received amount of a quote are the promised ones, and those of a transfer are the ones that were
used. A customer's account has a user and no currency. An account
of our own has a currency and no user. The rules that span two tables, such as that a settlement belongs to the hold of
the same transfer, are foreign keys on columns that the database works out itself.

**Money**: a `BigDecimal` together with a `Currency`, an enum in which each currency has its number of decimals: USD,
EUR and CAD two, JPY none, KWD three. The currency sets the decimals where an amount enters, is read or is rounded, so
`10.5` and `10.50` USD are the same amount everywhere. An amount with too many decimals is `400`. The columns are
`DECIMAL(19, 3)`, because three is the most that a currency here has.

**Ledger**: every change of money is a ledger transaction whose entries add up to zero in one currency. Entries are
only inserted, never edited. The receiver's side is their account, or `bank_clearing_<bank>_<currency>` when a bank sends the
money. A scheduled transfer inside is held against `in_transit_<currency>` until its day.

| Kind | When | Entries | Resolves | Posted | Held |
|---|---|---|---|---|---|
| `HOLD` | created, through a bank or with a later date | sender minus amount and fee, clearing or in transit plus, `fee_income` plus | | same | up |
| `POST` | `SETTLED` | the same as the hold | the hold | down | down |
| `CANCEL` | `REJECTED`, or the date of an inside transfer has come | the opposite of the hold | the hold | same | down |
| `MOVE` | created inside, or its date has come | sender minus amount and fee, receiver plus, `fee_income` plus | | down, receiver up | same |
| `REVERSE` | `RETURNED` | sender plus amount, clearing minus | the post | up | same |

Between two currencies, each row is two ledger transactions, one per currency. Our own `exchange_<currency>` accounts
stand between them: the first takes in what the sender sends, and the other pays out what the receiver gets.

`resolves_id` names the transaction that a new one settles or undoes. A hold is posted or cancelled once:
`settled_hold_id` is unique. A post is reversed once, because the id of that `REVERSE` comes from its transfer.

**Balances**: posted is the starting balance plus the entries of every kind except `HOLD` and `CANCEL`. Held is the sum
of the holds that nothing resolves. Available is posted minus held. Posted and held are stored as second copies of the
ledger, so the balance check reads one row. They stay equal because one database transaction, holding the lock on the
balance row, writes both. Each currency has its own row, so a payment in dollars does not wait for one in euros. The
balances of our own accounts (clearing, in transit, fee income, exchange) are not stored: every transfer would wait for their lock.
Add up their entries when one is needed.

**Access paths**: every lookup is by primary key or unique key, except the due transfers, by status. The ledger uses an
index on `(account_id, id)`, and reads each entry's kind by primary key.

**Approach**: stored balances under a row lock, over summing the ledger on each request. A transfer costs O(1) instead
of O(entries of the account). The cost is that transfers from one balance run one at a time. Each movement inserts at
most seven rows. All movements of one request go in one batch per table, with one update of each balance.

**States**: `Transfer` is sealed, with one record per state. A state has only the moves that are legal from it.
`Transfer.start` turns a quote into a `FirstRequest`: `Pay` with a `CompletedTransfer`, or `Send` with a `BankTransfer.Pending` or a
`ScheduledTransfer`. It becomes that transfer when its money has moved, or `Rejected` when there is too little. A `CompletedTransfer` is final. On the payment date, the `send` of a `ScheduledTransfer` leads to a `Pending`, or it waits: with `DeliverInside` until it is a `CompletedTransfer`, or with `Return` until it is a
`CancelledTransfer`, which is final. From `Pending` the bank decides. This is the state once the ledger did what the event asks for:

| State | Stored as | `SETTLED` | `REJECTED` | `RETURNED` |
|---|---|---|---|---|
| `Pending` | `PENDING` | `Settled` | `Rejected` | `ReturnedEarly` |
| `ReturnedEarly` | `PENDING`, return received | `Returned` | refused | refused |
| `Settled` | `SETTLED` | refused | refused | `Returned` |
| `Rejected`, `Returned` | the same name | refused | refused | refused |

Until then the transfer keeps its status and waits: with `Deliver` after `SETTLED`, and with `Return` after `REJECTED`, or after `RETURNED` on a
`Settled`. A `ReturnedEarly` that settles waits for both, one after the other: it is `SETTLED` once the first is done, and `Returned` after the second. A `Pending`
that becomes `ReturnedEarly` waits for nothing, because its money stays held.

**Payment date**: `DueTransferJob` looks every minute for scheduled transfers that are due, through an index on the
status. Each is sent in its own transaction, so one failure does not stop the others. Every copy of the scheduler runs
the job: the row lock and the state let one of them send. The hold makes sure that the money is there on the day.
When the rate fell too far, the transfer waits with `RETURN` on both routes. Otherwise a bank gets it at once. Inside, it waits with `DELIVER`, and `transfer-consumer` cancels the hold and moves the money in one transaction. The job
leaves out transfers that wait, so it decides only once.

**Limit on the rate change**: a quote that is used at once keeps its price, because it is valid for only 30 seconds.
The limit is for a scheduled transfer. With a limit, what the receiver gets is not fixed until the payment date. So at
first it holds only the sender's currency: the amount and the fee. On the day the rate is read before the row is locked. Within
the limit, the other currency is held for the bank, or the transfer inside waits with `DELIVER` and that price. Beyond it, it waits with `RETURN`, which cancels the hold. No
later rate changes what was decided. Without
a rate nothing is sent, and the job tries again. After an outage it uses the rate it finds then, not the one of the
payment date. The limit still protects the receiver. The transfer then has the price that was used, and its
quote the price that was promised.

**Exchange rates**: `ExchangeRateJob` fetches all rates every minute and saves each as a new row, so the table is also
the history. A rate that cannot be right (zero or less, a million or more, more than 18 decimals) is left out with an
error in the log. A lookup reads Redis, then the newest row, and keeps that in Redis for 60 seconds
(`exchange-rates.cache-for`). The provider's own time for a rate, `published_at`, decides
which one is the newest and how old it is. One that is more than a minute ahead of our clock at the fetch is
left out, because clocks differ a little. A lookup checks only that a rate is not too old, not that it is ahead. A rate that was published more than 10 minutes ago is refused (`exchange-rates.max-age`), also when it was fetched just now: a quote then gets `503`,
and a scheduled transfer that needs a rate waits.

Of several copies of the app, one fetches: before each fetch a copy takes a lease in Redis, for 90% of
`exchange-rates.fetch-every`. It does not give it back, so another copy whose timer runs a few seconds later skips its
turn too. While the job runs, the copy renews its lease, so a slow run stays the only one. When the copy that has it stops, another one fetches once the lease ends. When
Redis fails during a run, the lease can end before the run does, and another copy can start: a metric counts it. Without Redis every copy fetches, because two
fetches do no harm and none would stop the quotes.

The `jobs` module does this for every class that implements `Job`: such a class has a name, the time between two runs, what to do
without Redis, and the work. The module schedules it, takes the lease, and logs and counts a failed run. A job whose rows are locked one
by one, such as the one for scheduled transfers, does not use it: its copies share the work.

The `retries` module does the same for requests that arrive over Kafka: an app writes a `RequestHandler` with its topic, the delays
before each retry, and the work. An exception means that there is no answer yet. The message then goes to the topic of the next delay, so it
holds up no other request. After the last try the module counts it in `transfer.requests.exhausted` and lets it go: the row in the
database still waits. The app imports `retries.properties`, and makes its topics when it starts. So it starts before anything sends to them:
a broker that makes a topic by itself can give it one copy, and the app cannot change that. `./gradlew :retries:kafkaTest` tests it with a real
Kafka of at most 1 GB. It is not part of the build, and runs in CI.

After each save, the copies of all fetched rates are deleted from Redis, in one call. The other way around, a lookup in
between would put the old rate back. The job does not look for the rates that changed: deleting an unchanged
one costs a single read of the database every minute. A delete is tried 4 times. When all fail, the old
rates count until their copies expire, so for at most 60 seconds, and the next run deletes them again. The same
happens when the app stops between the save and the delete, or when a lookup read the old row just before the save and
writes it to Redis just after the delete. The `cache` module does the work in Redis: another cache needs only a name, a time to keep, and a `CacheFormat` that writes
its values as text and reads them back. Each call returns a
`CacheResult`: `Found`, `Missing`, `Unreadable` or `Unavailable` for a read, `Done` or `Unavailable` for a write. So nobody can mistake a
Redis that is down for a rate that is not cached, and code that ignores the result does not compile. A lookup then logs a
warning and reads the database, and the job counts the failed delete. A copy that cannot be read is replaced by the rate in
the database.

A lookup trusts what is in Redis, so whoever can write there can set a price. Before real use, let only `exchange-rates`,
`transfer-service` and `scheduler` reach it, over TLS, each with its own user that can only use the keys it needs.

**Size of the rate table**: every fetch adds a row per pair, 1,440 a day. A row takes about 160 bytes with its indexes, so
6 pairs make 3.2 million rows and 0.5 GB a year, and 32 million rows and 5 GB in ten years. A test with 7.9 million rows on
PostgreSQL 17 found the newest rate in about 0.1 ms, after reading 5 pages. The index starts at the newest rate of a pair, so
history does not slow a lookup down. That is why there is no second table for current rates and no partial index. For many
currencies, store each one against the dollar and calculate the others: 150 currencies are then 149 pairs, not 22,350.

**Metrics**: `exchange-rates` sends these over OpenTelemetry (OTLP) every minute. The app sets no alarm; the monitoring does.
`ledger-service` sends every 10 seconds how many calls it gets over gRPC and how long they take, as `grpc.server`. Times are in seconds, and
each instance has an id of its own, `service.instance.id`.
The metrics of its own are in the second table. `ledger-reader` sends `grpc.server` too, and its connections in use as `hikaricp.connections.active`.
`scheduler` and `transfer-consumer` send theirs every minute, in the third table.
An app that needs metrics adds the `metrics` module and imports its `metrics.properties`. A class then asks `Metrics` for a counter, a timer, a
distribution, a value or an age. The settings of the app give the limits of the histograms.

| Metric | What it is | Alarm when |
|---|---|---|
| `job.turns` | Times a copy wanted to run a job. The tag `job` has its name, `result` is `taken`, `held-by-another-copy` or `redis-down` | `redis-down` grew in the last 5 minutes |
| `job.lease.renewal.failures` | Times a running job could not keep its lease, with the tag `job` | it grew in the last 5 minutes |
| `job.failures` | Runs that failed, with the tag `job`. For the rates: also when the provider sent no usable rate | it grew by 3 or more in the last 5 minutes, over all copies |
| `exchange.rates.invalidation.failures` | Fetches after which the copies in Redis could not be deleted | it grew in the last 5 minutes |
| `exchange.rates.age` | Time since the provider published the oldest rate of the last save, in seconds. A copy sends it from its first save on | the lowest value of all copies is over 5 minutes, or missing for 2 minutes: at 10 minutes quotes between currencies stop |

| Metric of the ledger | What it is |
|---|---|
| `ledger.requests` | Requests that got an answer, by `call`, `request`, `outcome` and `reason`. A repeat counts again |
| `ledger.requests.unanswered` | Requests whose caller got no answer, by `reason`: `not_the_writer`, `queue_full`, `caller_gone`, `not_saved`, or `failed` when the app itself failed on the call. A request that got its answer after its caller had gone is in both |
| `ledger.queue.size`, `ledger.queue.duration` | How many requests wait, and how long each waited before its batch |
| `ledger.batch.size` | How many requests are saved together. Each batch counts once, also one that fails |
| `ledger.batch.failures` | Batches that were not confirmed as saved, by `reason`. The database can have one all the same, when only its confirmation failed. The repeat then finds it. After `request_failed`, `balance_changed` and `save_failed` the requests are saved one at a time, and one that then fails alone is not counted. After `connection_lost`, `lock_lost` and `java_error` the instance stops being the writer |
| `ledger.save.duration` | How long a save took, by `result`: `saved`, `refused_by_check` or `failed`. The requests that are saved alone are in it too |
| `ledger.writer.active` | 1 for the writer and 0 for the others, so the sum is normally 1. While the writer changes it can be 0 or 2 for a short time. An app sends for the last time when it begins to stop. So the last value of a writer that stops is 1, and what it saves after that is in no metric |

| Metric of the requests to the ledger | What it is |
|---|---|
| `transfer.requests.oldest.age` | How long the oldest request waits, by `request`, or 0. Every `scheduler` reads it from the database, so it is there when the consumer is down |
| `transfer.requests.duration` | How long a request waited for its answer, by `request`, and `first` when it was the first of its transfer |
| `transfer.requests.exhausted` | Messages whose last try got no answer, by `request` |

| Metric of an app that calls the ledger | What it is |
|---|---|
| `ledger.calls` | What the app got from the ledger, by `call` and `result`. `Record` has `recorded`, `refused`, `error`, `no_answer` and `breaker_open`. The reads `FindBalances`, `FindPostedBalances` and `FindEntries` have `answered`, `error`, `no_answer` and `breaker_open`. With `breaker_open` no call was made |
| `ledger.breaker.open` | 1 while the app does not call the ledger, or only tests it, and 0 when it does. `target` is `writer`, `reader` or `posted_balance` |

**The real ledger in the tests of another app**: `LedgerApps`, a test fixture of `ledger-service`, starts the writer and the reader from the jars that
are deployed. Each has a process of its own, and the tables are in the database `ledger` of the PostgreSQL of the tests. A module applies `gradle/ledger-apps.gradle` for it.
The apps stop when the tests end, also when these are killed. A test opens accounts with `openAccount`, and ends with `booksAreRight`.

**Circuit breaker**: when half of the last 20 calls to the ledger got no answer, the app stops calling it, so nobody waits for a ledger that is
down. After 1 second for the writer, or 10 for the reader, it lets 3 calls through. When fewer than half of them fail, it calls the ledger again.
A refusal or an error is an answer, so it does not count. A ledger with too much to do counts as one without an answer: when the queue of the writer is
full, or too many reads of the posted balance run at once. The writer, the reader and the reads of the posted balance have a breaker each. A
payment that was not sent has no answer yet, as when the ledger does not answer. Each instance of an app has breakers of its own, in memory. The settings
are `ledger.client.breaker.*`.

**Waiting requests**: a transfer can wait for the ledger to move its money. `transfer-consumer` gets a message, reads the transfer, and
carries out what it waits for at that moment, so an old message or a second one does no harm. The row lock lets only one instance
do it. With too little money the transfer becomes `REJECTED` with `AM04`, in the same database transaction. A first request that is younger
than 5 seconds is left to the call of the customer that made it.

**Reasons**: `transfer-service/src/main/resources/iso20022/` has the ISO 20022 lists for rejections and returns, a code and its text per
line. They are read once, at the start, and stay in memory. The table keeps only the code.

**Transactions**: `sendScheduled` and `carryOut` on `TransferService`, and `receive` on `BankEventService`, each
open one with `database.inTransaction`. `create` opens two: one saves the transfer, and one moves its money. `receive` moves none: it saves the event together with what the transfer waits for. `sendScheduled` saves the price of the day together with what the transfer waits for, or,
for a bank, together with the hold of what the receiver gets. The exchange rate is read before it opens. Everything inside the block is saved together or
not at all. The block receives a `DbTransaction`, and every method that locks or writes takes it as a parameter, so
none of them can be called outside a block. There are two exceptions, saving a quote and saving exchange rates. Each is one
insert that moves no money, so there is nothing to save together with it. The rates do not depend on each other: when some are saved
and others not, the next run saves a full set again. The architecture test names both methods.

**Failure**: a bad body stops at the controller. A broken rule throws from the model, the transaction rolls back, and
the handler answers. Nothing is stored for a refused request or event, except a transfer with too little money: that is saved as `REJECTED`. A ledger transaction that does not add up to
zero cannot be built. That is a bug in our code, so it answers `500` and moves no money. A new transfer is saved by then, and keeps waiting.

**Ledger checks**: after every API test, `cleanup()` in `ApiSpecification` checks that all entries add up to zero, that
each ledger transaction has at least two entries in one currency that add up to zero, and that each stored balance
equals its entries. `LedgerSpec` checks the same after each step of a transfer.

**Slices**

1. Quote, create and read a transfer, with holds, keys and errors (R1 to R4, R12)
2. Bank events and the ledger, with duplicates and early returns (R5 to R9, R13, R14)
3. Requests at the same moment, and a restart (R10, R11)
4. The route, the fee and conversion, inside and through a bank (R15 to R17, R19, R22, R23)
5. Payment details, reasons and the payment date (R24 to R29)

**Questions, with the answer taken**

1. Does a failed request use up its key? A quote request does not. A transfer with too little money uses up its quote: a customer who adds money
   asks for a new quote (R12).
2. Is a second `SETTLED` with a new `eventId` an error? Yes, `409`: it hides no money change and shows a bank fault
   (R13).
3. Does a replay show the transfer as first created, or as it is now? As it is now, with `201`.
4. Does a bank's return give the fee back? No: we did the work of the transfer (R19). A rejected transfer
   costs nothing.
5. Does a quote check the balance? No: it holds no money, so only the check on the transfer can be trusted.
6. When is the money of a later payment taken? It is held at once. The customer cannot use it until then, and the
   payment cannot fail on the day for lack of money (R28).

## Decisions

| Decision | Standard pattern, who uses it | We do | We leave out, and when it would matter | Sources |
|---|---|---|---|---|
| Two writers at once | Lock the row before reading it, in the same order everywhere (PostgreSQL docs) | Lock the quote or the transfer, then the balances in order of account and currency, then check and write | Retrying on version conflicts, better when one account has many writers | [PostgreSQL](https://www.postgresql.org/docs/current/explicit-locking.html) |
| Price before payment | The quote is a resource of its own, and the transfer names it (Wise, Airwallex) | A `quotes` table, and one transfer per quote | Several transfers from one quote, once a customer pays many people at one rate | [Wise](https://docs.wise.com/api-docs/api-reference/quote), [Airwallex](https://www.airwallex.com/docs/payouts/transfers/create-a-transfer.md) |
| Duplicate create | Client key, stored with the result; other parameters are an error (Stripe) | Account and key unique together, body compared with the stored quote, without what we filled in for its `omitted_fields` | A scope per calling service, once callers log in. Key expiry, once the table grows. Stripe v1 also replays failures; v2 retries them, and we follow v2 | [Stripe](https://docs.stripe.com/api/idempotent_requests) |
| Duplicate event | Log the event id, skip logged ones (Stripe) | Bank and event id are the primary key, inserted in the same transaction as its effect | An inbox and a worker, when the bank sends faster than we commit | [Stripe](https://docs.stripe.com/webhooks) |
| Events out of order | The receiver must not depend on order (Stripe) | Remember an early return on the transfer, apply it when `SETTLED` arrives | A general event buffer, when more than one type can come early | [Stripe](https://docs.stripe.com/webhooks) |
| Recording money | Double entry: every transaction balances to zero (Square, TigerBeetle) | Entries that add up to zero per movement and currency, holds included, with `bank_clearing_<bank>_<currency>` as the outside | A stored clearing balance, once it is read often. Matching the clearing account to the bank's statement, once the bank sends one | [Square](https://developer.squareup.com/blog/books-an-immutable-double-entry-accounting-database-service/), [TigerBeetle](https://docs.tigerbeetle.com/concepts/debit-credit/) |
| Reserving money | Two phases: a pending transfer is later posted or voided (TigerBeetle) | A `HOLD`, resolved once by a `POST` or a `CANCEL` | Posting part of a hold, once the bank can settle part of a transfer | [TigerBeetle](https://docs.tigerbeetle.com/coding/two-phase-transfers/) |
| Undoing posted money | Posted entries never change; a second, reversing transaction undoes them (Modern Treasury) | A return adds a `REVERSE` that points at the `POST` | Several reversals of one post, once the bank can return part of a transfer | [Modern Treasury](https://docs.moderntreasury.com/ledgers/docs/transaction-status-and-balances) |
| Available balance | Posted minus pending money out (Modern Treasury) | Derived from posted and held | Holds that expire, when the bank may never answer | [Modern Treasury](https://moderntreasury.com/journal/how-to-think-about-ledger-balances) (search summary only, unchecked) |

## Assumptions

R11 to R14 and R19 above. Also: a transfer is at most 10,000,000,000.00, which fits the database columns also after
conversion. A currency is one of the `Currency` enum, an amount is a JSON number above zero, and
an event id sent again for an unknown transfer is `404`.

### When the rate moves before the payment date

| Company | What it does |
|---|---|
| Wise, [guaranteed rate](https://wise.com/help/articles/2448203/whats-a-guaranteed-rate) | Cancels and refunds when the rate drops 5% or more before the money arrives |
| Wise, [scheduled transfer](https://wise.com/help/articles/2978063/what-are-scheduled-transfers) | Uses the rate of the day, without a limit |
| Stripe, [FX Quotes](https://docs.stripe.com/payments/currencies/localize-prices/fx-quotes-api.md) | Ends a quote when the rate moves past 1% for a transfer, or 3.5% for a payment |
| Airwallex, [transfer](https://www.airwallex.com/docs/payouts/transfers/create-a-transfer.md) | The caller picks: lock the rate now, or take the rate of the day |

We take the cancel from Wise and Stripe, and the choice from Airwallex. The customer picks the percentage.

## AI use

An AI wrote the code, the tests and these notes. An engineer directed the design and decided on changes along the way.
The project setup came from a script. [WALKTHROUGH.md](WALKTHROUGH.md) explains the code step by step.

## With more time

- **Nothing calls the bank.** A transfer that is `PENDING` waits for events, as the task describes. A real bank needs
  an outbox row, saved with the hold, and a worker that sends the holder, the receiver and the message to it.
- A completed transfer between our accounts cannot be refunded. That is for our own staff, so it needs an admin API with
  a login. It would write a `REVERSE` of the `MOVE`.
- A scheduled transfer cannot be cancelled by the customer. That needs a request that writes a `CANCEL`.
- Without a limit on the rate change, the price of a scheduled transfer stays fixed for up to 30 days
  (`transfers.max-days-ahead`), and we carry the risk of the rate. `transfers.default-max-rate-change-percent` moves
  that risk to the customer.
- Banks do not work on weekends and holidays. A payment date does not know that yet.
- An IBAN has check digits. Checking them would refuse most typing mistakes before the bank does.
- An address of a person is private. It is in `GET /accounts/{id}`, so that needs a login before real use.
- An account has one user. A joint account needs a table between the two.
- An account has one bank. Choosing a bank per transfer, by price or by outage, needs a rule and a retry at the next
  bank.
- **Exchange rates come from a file.** Before real use, call a rate provider, with a timeout. The table has the rates of
  earlier days, so a late payment could get the rate of its payment date. Our
  exchange accounts also carry the risk of the rate until the currency is really bought.
- A rate that is wrong but possible, such as 9.2 for 0.92, is accepted. A limit on the change between two fetches would
  stop it.
- When the provider leaves out one pair, `exchange.rates.age` does not show it, only the refused quotes do.
- The file has no time of its own, so its rates count as published when they are read. A real provider must send a time,
  and publish new rates every minute. With fewer, we fetch the same rate again, and one that is over 10 minutes old is refused.
- A quote can use a rate that is about a minute old, or 10 minutes when fetches fail, and we carry the difference.
- Improvement: a daily job that moves old exchange rates to cheap storage, such as S3, and then deletes them from the
  table. No transfer needs them, because each quote stores the rate it used.
- A bank gets money in the received currency, but nothing checks that this bank can pay out in it. Add the currencies a
  bank supports before adding a currency.
- A new currency needs a line in `Currency`, a migration with its clearing, in transit, fee and exchange accounts, and its rates.
  A new bank needs a line in `Bank` and a clearing account per currency. A
  start-up check could refuse to run when one of these accounts is missing.
- Quotes that nobody uses stay in the table. Delete expired ones once it grows.
- **`/bank-events` accepts anyone.** The task defines no signature, so none is checked. Before real use, verify each
  bank's own signature on its own address and add authentication to the other endpoints.
- The ledger returns every entry, as the task asks. It needs pages, and at 100 times the data it breaks first.
- Transfers from one balance run one at a time. A very busy one would wait, then fail with `500` after 10 seconds. The transfer
  is saved by then, so `transfer-consumer` tries it again.
  Money coming in does not need the check, so it could be added up later instead of taking the lock. For money going
  out, one balance can be split over several rows, each with its own lock and part of the money.
- No request opens a balance in a new currency. Until then a currency that the account does not hold is refused.
- A JSON number sent as `counterparty` or `accountId` is read as text instead of refused.
- Idempotency keys and event ids are kept forever. Give them an expiry once the tables grow.
- Run the three ledger checks from `cleanup()` on the live data on a schedule, and alert on a difference.
- A request that creates a customer and opens its balances.