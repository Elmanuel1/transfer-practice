# Transfers: notes

## How to run and test

```bash
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/transfers
export SPRING_DATASOURCE_USERNAME=... SPRING_DATASOURCE_PASSWORD=...
./gradlew :transfer-service:bootRun                    # http://localhost:8080
SERVER_PORT=8081 ./gradlew :transfer-service:bootRun   # another port
./gradlew :scheduler:bootRun                           # sends scheduled transfers on their day, and asks the ledger about late ones
RETRIES_TOPICS_COPIES=1 RETRIES_TOPICS_MINCOPIESINSYNC=1 \
  ./gradlew :transfer-consumer:bootRun                 # carries out what transfers wait for, here with one Kafka broker
./gradlew :exchange-rates:bootRun                      # fetches the exchange rates every minute
./gradlew test                                         # tests and architecture rules
./gradlew build                                        # everything the pre-commit hook checks
```

The database is PostgreSQL. Without its address no app starts. The migrations create the tables of both databases, and in the ledger our
own accounts for bank clearing, fees and exchange, but no customers. No request creates a customer. In the database of the transfers, insert a row in
`users` and one in `accounts`. In the ledger, insert one in `accounts` with the same id, and one in `balances` for each currency.

`transfer-service`, `scheduler` and `transfer-consumer` need the addresses of the ledger, and the last two also those of the proxies of the banks, see [README.md](README.md). Without them they do not start.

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
| R1 | A transfer to someone outside is `IN_PROGRESS`; it lowers available by the amount and the fee, and posted only when the bank paid | asked |
| R2 | A key belongs to one account: the same body returns the first quote, another body is `422`, also when it only leaves out or adds a field, and a copy at the same moment can get `409` and is sent again; another account can use the same key | asked |
| R3 | `400` missing key or invalid body, `404` unknown account, `422` wrong currency, or too little available for the transfer | asked |
| R4 | `GET /transfers/{id}`, `GET /quotes/{id}` and `GET /accounts/{id}`, or `404` | asked |
| R5 | A payment that the bank made lowers posted, one that it did not make gives the amount and the fee back, and money that it sends back later gives back the amount | asked |
| R6 | The same answer of a proxy again changes nothing | asked |
| R7 | Money that comes back before the ledger has delivered the payment is kept, and follows | asked |
| R8 | An answer that can never apply changes nothing, and calls a person | asked |
| R9 | The statement lists each payment and its fee as soon as the money leaves, newest first; starting balance plus entries equals available | asked |
| R10 | R1 to R9 and R15 to R17 hold when requests arrive at the same moment | asked |
| R11 | Data survives a restart, also a killed process | asked, the kill is assumed |
| R12 | A key whose quote request failed is free: a retry runs again. A transfer that was refused for too little money stays `REJECTED` with `AM04`, and a new try needs a new quote | assumed |
| R13 | The first final result of a payment counts, and a later one changes nothing | assumed |
| R14 | Only a payment that the bank made can come back | assumed |
| R15 | `POST /quotes` gives the fee, the rate and the received amount, and moves no money | asked |
| R16 | `POST /transfers` with a quote id works once per quote, at the quoted price: inside the money moves, through a bank it leaves the sender and is on its way; an expired quote is `409` | asked |
| R17 | The fee share is a setting; the exchange rate comes from its own service, which has its own app. The provider is a file here | asked |
| R19 | The fee is rounded up and the received amount down. A bank's return keeps the fee and uses the rate of the transfer; a rejection gives the fee back | assumed |
| R20 | Each bank has a proxy of its own, which turns the format of the bank into the one contract of all proxies | asked |
| R21 | A transfer keeps the bank of its account, and only the proxy of that bank is asked about it | asked |
| R22 | One request for every transfer; the service picks the route from the kind of counterparty. An unknown account id is `404`, never sent to a bank | asked |
| R23 | Someone outside can receive another currency than the sender sends | asked |
| R24 | Someone outside has a name, an account number and a bank (BIC); a transfer can carry a message of 140 characters | asked |
| R25 | A user has a name and an address, and can have several accounts. Each account has one user | asked |
| R26 | A rejection or return keeps the bank's ISO 20022 reason code, and the API explains it; an unknown code does not stop the result | asked, the unknown code is assumed |
| R27 | A transfer id is a version 4 UUID, the format of the ISO 20022 tracking id (UETR) | asked |
| R28 | A later payment date takes the money at once and sends it once on the day, at the quoted price; without a date it leaves today | asked, taking the money at once and the limit of 30 days, a setting, are assumed |
| R29 | A limit in percent on a fall of the rate, per transfer or as a setting: a later payment is then sent at the rate of the moment it is sent, or cancelled when that fell by more | asked, cancelling and counting only a fall are assumed |
| R30 | A quote is a resource of its own: it never changes, and stays readable next to the rate that was used | asked |
| R31 | An account holds one balance per currency. Money moves between them at a quoted rate; the wrong balance is never used | asked |
| R32 | A customer can cancel a transfer until its money goes to the receiver. The bank decides about a payment that it may have. All the money comes back, also the fee. Later, but before the transfer has ended, the request is accepted and the answer is `REJECTED`. One that has ended is `409` | asked |

**Quote, then transfer**: a quote says what the customer asked for and what it costs. It has its own table and
endpoint, and moves no money. Sending its id creates the transfer. `Counterparty` is our own account or someone
outside, which decides the route, and the quote keeps the bank, or none. `Transfer.start` follows it: inside, the money
moves at once; outside, it is on its way until its bank has decided. A later payment date takes it from the sender first on both routes. The
caller sends the same two requests for both.

**Modules**: `ledger-model` has the currencies with their decimals, the banks, the id of a balance, and `RequestValidator`, which checks a request against the rules in its proto file. `database` opens a transaction.
`core` uses both, and has the rules, the services and the repositories. All money is in the ledger. `ledger-client` calls it,
and `LedgerRequestMapper` in `core` says what a waiting transfer asks it. Four apps are built from `core`. `transfer-service` answers
customers. `scheduler` sends what is due, so a busy API does not slow it down, and each can have its own
number of copies. `transfer-consumer` carries out what a transfer waits for, when a message says that it waits. `exchange-rates` fetches the rates, so a slow provider never holds up a quote. It
starts only the parts of `core` for exchange rates. They share one PostgreSQL. The two apps of the ledger share another. No app has Flyway: a container for each database runs its migrations, and is deployed separately from the apps. So the database user of an app
cannot change a table.

**Structure**: a folder per layer, and in it a folder per entity, such as `account`, `quote`, `transfer` or
`bankpayment`. Architecture tests fail the build when a class is outside such a folder,
so `services.quote` is the only place for `QuoteService`. One transaction can still span several entities, such as a quote and its
transfer; the services pass its `tx` along.

- `models`: a `Quote` is a `TransferOrder`, what the customer asked for, with its `Price`. It knows nothing of
  transfers. A `Transfer` points at its quote and is a `ScheduledTransfer`, a `CancelledTransfer`, a `BankTransfer`,
  a `CompletedTransfer`, a `WaitingTransfer`, which has asked the ledger service and has no answer yet, or a `WaitingForBank`, whose money the ledger took and which the proxy of a bank has to pay. Each state is a type, and owns the moves that
  are legal from it. An `Account` is an `AccountRow`, the person and the bank, with one balance for each currency from the ledger.
  `QuoteRow` and `TransferRow` are the flat rows.
- `services`: `QuoteService` prices an order at the rate of the moment and saves the quote. `TransferService` creates
  transfers from quotes and sends the scheduled ones, and `BankPaymentService` asks the proxy of a bank, and saves what the transfer becomes with its answer. `AccountService`
  puts an account together from our table and the ledger. Each uses only its own repository. Only the ledger changes a balance. Each is an interface with one hidden `Impl`. Architecture
  tests require that, and exactly one repository per service.
- `repositories`: one interface per entity, with its SQL in a hidden `Impl`.
  A transfer is read together with its quote, with a join, because it means nothing without it.
- `clients`: what we ask of others, behind an interface. `ExchangeRateCache` keeps copies of the rates in
  Redis, with the `cache` module. In `exchange-rates`, `ExchangeRateProvider` fetches them; `FileExchangeRateProvider` reads a file, and a real
  provider replaces only that class.
- `apis`: controllers and their request and response types, jobs, and what handles a message from Kafka.
- `config`: the settings, checked when an app starts, the ISO reason codes, read once at the start, and the shared
  check of the `Idempotency-Key` header.
- `database`: opens a database transaction, and gives out the `DbTransaction` that proves one is open.
- `exception`: one class per failure, and the handler that maps them to HTTP.
- Next likely requirement, a new answer of the proxies: one record of the sealed `PaymentAnswer`, the `switch` case that the compiler then
  demands, and one method on the state it is legal from. A new kind of movement also needs a
  `WaitingTransfer` that asks for it, a `LedgerRequest` with its case in `TransferRow.toTransfer` and in `LedgerRequestMapper`, a migration for the check on
  `waiting_for`, and a request that the ledger knows.

**Model**: `users(id, name + address)`, `accounts(id, kind, user_id, bank, currency)`, `quotes(id, account_id + idempotency_key unique, amount, currency,
receiver_account_id, or receiver_name + account number and bank, received_currency, payment_date, max_rate_change_percent, message, omitted_fields, bank,
fee, exchange_rate, received_amount, expires_at)`, `transfers(id, quote_id unique, status, return_received,
reason_code, exchange_rate, received_amount, waiting_for, waiting_since, cancellation)`,
`exchange_rates(id, from_currency, to_currency, rate, published_at, fetched_at)`. `waiting_for` is the request to the ledger service that has no answer yet, or `SEND_TO_BANK` or `RESULT` while the proxy of a bank has to send the payment, or to say what became of it. The job that asks the ledger leaves these two out. `transfer-service` saves each new transfer as waiting, and then asks the ledger. Without an answer, `transfer-consumer` asks again. Once the ledger took the money for a bank, and on the payment date of a scheduled transfer, the column has `SEND_TO_BANK`. The result of the bank changes it to `DELIVER` or `RETURN`. `transfer-consumer` carries all of these out. It then empties the column, or fills in the `RETURN` that follows when the bank sent the money back early. The publication `waiting_transfers` says which transfer changed and what it waits for, and nothing else of it. `cancellation` is what became of the wish of the customer to cancel. An empty `bank` means that the money stays
inside. `omitted_fields` names which of the received currency, the payment date and the rate limit the customer did not send, because their columns can have what we filled in. The rate and received amount of a quote are the promised ones, and those of a transfer are the ones that were
used.

**Money**: a `BigDecimal` together with a `Currency`, an enum in which each currency has its number of decimals: USD,
EUR and CAD two, JPY none, KWD three. The currency sets the decimals where an amount enters, is read or is rounded, so
`10.5` and `10.50` USD are the same amount everywhere. An amount with too many decimals is `400`. The columns are
`DECIMAL(19, 3)`, because three is the most that a currency here has.

**Ledger**: a database of its own, which only `ledger-service` writes. A transfer asks it for one of four things. Each writes one or more
transactions, and a transaction moves money between two accounts, in one currency, with an entry on each side.

| Request | When | Moves |
|---|---|---|
| `pay` | created, to one of our accounts | the amount from the sender to the receiver, and the fee to `fee_income` |
| `send` | created, through a bank or with a later date | the amount from the sender to `in_transit`, and the fee to `fee_income` |
| `deliver` | `SETTLED`, or the date of an inside transfer has come | the amount from `in_transit` to the bank, `bank_clearing_<bank>`, or to the receiver |
| `return` | `REJECTED`, the rate fell too far, or the customer cancelled | the amount and the fee back to the sender |
| `return` | `RETURNED` | the amount from the bank back to the sender. The fee stays with us |

Between two currencies the money goes through our account `exchange`: it takes in what the sender sends, and pays out what the receiver gets.
Entries are only inserted, never edited. The ledger does each request of a transfer once, and gives a repeat the same answer.

**Balances**: the ledger stores the available balance: the starting balance plus all entries. The posted balance is worked out when somebody asks for it: available
plus the money that is still in transit, with its fee. The API shows both. A quote reads only the available balance, because it needs only the currencies.

**Access paths**: every lookup is by primary key or unique key, except the due transfers, by status.

**Approach**: save first, then ask. A transfer is saved as waiting, then the ledger is asked while no database transaction is open, and then the
answer is saved. So a crash at any point leaves a row that says what is still to do, and a repeat does no harm. No transaction covers both databases, so for a moment
the ledger can have the money of a transfer that still waits. The cost is one more save for each transfer. No payment locks a balance: the one writer of the ledger takes the payments in order.

**States**: `Transfer` is sealed, with one record per state. A state has only the moves that are legal from it.
`Transfer.start` turns a quote into a `FirstRequest`: `Pay` with a `CompletedTransfer`, or `Send` with a `BankTransfer.InProgress` or a
`ScheduledTransfer`. It becomes that transfer when its money has moved, or `Rejected` when there is too little. An `InProgress` then is a `WaitingForBank`. A `CompletedTransfer` is final. On the payment date, the `send` of a `ScheduledTransfer` leads to a `WaitingForBank`, or it waits: with `DeliverInside` until it is a `CompletedTransfer`, or with `Return` until it is a
`CancelledTransfer`, which is final. From `WaitingForBank` the bank decides. This is the state once the ledger did what the result asks for:

| State | Stored as | The bank paid | It did not pay | The money came back |
|---|---|---|---|---|
| `WaitingForBank` | `IN_PROGRESS`, waiting for `SEND_TO_BANK` or `RESULT` | `Settled` | `Rejected`, or `CancelledTransfer` when the customer cancelled | asked again later |
| `Settled` | `SETTLED` | no change | no change | `Returned` |
| `Rejected`, `Returned` | the same name | no change | no change | refused, and a person is called |

Until then the transfer keeps its status and waits: with `Deliver` once the bank paid, and with `Return` once it did not pay, or once the money of a
`Settled` came back. When the money comes back while the transfer still waits with `Deliver`, it is a `ReturnedEarly` and waits for both, one after the other: it is `SETTLED` once the first is done, and `Returned` after the second.

**Cancelling**: `cancel` is a move of each state, decided from the row alone, under its lock. A `ScheduledTransfer` waits for `Return`, and is then a
`CancelledTransfer`. A `Send` that has no answer only keeps the wish, because the ledger may or may not have the money. Once the ledger says that it took it, also when we learn that late, the
transfer waits for `Return`. So money is given back only after we know that it was taken. A `WaitingForBank` also keeps the wish, and its bank decides. In each other state that has not ended it is too late, and `REJECTED` is saved. The column has
`REQUESTED` or `REJECTED`, and the customer sees `ACCEPTED` when a transfer with `REQUESTED` is `CANCELLED`. A check in the database keeps `REQUESTED` only where it still leads to `CANCELLED`.
So an older version of an app cannot send a cancelled transfer to a bank: its change is refused, and tried again.

**The status before the ledger answers**: a transfer that is not for a later day is saved as `PENDING` before the ledger is asked, and a timeout leaves it so. It means
that we do not know yet whether the money was taken. `IN_PROGRESS` is saved once, when the ledger says that it took the money for a bank. `TransferResponse` shows a
`PENDING` transfer as `IN_PROGRESS`: the balance of the customer can be lower already, and we are working on the payment. A row that is `PENDING` and waits for nothing, or
for `DELIVER` or `RETURN`, comes from the version before `IN_PROGRESS`, and is read as in progress.

**Payment date**: `DueTransferJob` looks every minute for scheduled transfers that are due, through an index on the
status. Each is sent in its own transaction, so one failure does not stop the others. Every copy of the scheduler runs
the job: the row lock and the state let one of them send. The money left the sender when the transfer was created, so it is there on the day.
When the rate fell too far, the transfer waits with `RETURN` on both routes. Otherwise it waits with `SEND_TO_BANK`, and `transfer-consumer` gives it to the proxy of its bank. Inside, it waits with `DELIVER`, and `transfer-consumer` asks the ledger to deliver the money. The job
leaves out transfers that wait, so it decides only once.

**Limit on the rate change**: a quote that is used at once keeps its price, because it is valid for only 30 seconds.
The limit is for a scheduled transfer. With a limit, what the receiver gets is not fixed until the payment date. At first only the sender's currency leaves: the amount and the fee. On the day the rate is read before the row is locked. Within
the limit, the transfer waits with that price: with `SEND_TO_BANK`, or inside with `DELIVER`. Beyond it, it waits with `RETURN`, which gives the money back. No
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
by one, such as the one for scheduled transfers, does not need it: its copies share the work.

The `retries` module does the same for requests that arrive over Kafka: an app writes a `RequestHandler` with its topic, the delays
before each retry, and the work. An app can have several, each with a topic of its own. A message has the id of the transfer, and in `waiting_for` or `status` what it is about. An exception means that there is no answer yet. The message then goes to the topic of the next delay, so it
holds up no other request. After the last try the module counts it in `transfer.requests.exhausted` and lets it go: the row in the
database still waits. The app imports `retries.properties`, and makes its topics when it starts. So it starts before anything sends to them:
a broker that makes a topic by itself can give it one copy, and the app cannot change that. `./gradlew :retries:kafkaTest` tests it with a real
Kafka of at most 1 GB. It is not part of the build, and runs in CI.

An app that writes a `ConfirmHandler` instead gets the job `manual-confirm`, which runs through the `jobs` module. It counts the requests that a person has to look
at, and then lets the handler ask for every request that waits for long. The app imports `manual-confirm.properties`. `scheduler` has the handler and does not
listen to Kafka, and `transfer-consumer` listens and does not ask.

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

**Metrics**: `exchange-rates` sends these over OpenTelemetry (OTLP) every minute, and `scheduler` sends the three about jobs for `manual-confirm`. The app sets no alarm; the monitoring does. When to call somebody, and what to do then, is in [ALERTS.md](ALERTS.md).
`ledger-service` sends every 10 seconds how many calls it gets over gRPC and how long they take, as `grpc.server`. Times are in seconds, and
each instance has an id of its own, `service.instance.id`. The proxy of a bank also sends the `bank`.
The metrics of its own are in the second table. `ledger-reader` sends `grpc.server` too, and its connections in use as `hikaricp.connections.active`.
What else `transfer-service`, `scheduler` and `transfer-consumer` send every minute is in the last two tables.
An app that needs metrics adds the `metrics` module and imports its `metrics.properties`. A class then asks `Metrics` for a counter, a timer, a
distribution, a value or an age. The settings of the app give the limits of the histograms.

| Metric | What it is |
|---|---|
| `job.turns` | Times a copy wanted to run a job. The tag `job` has its name, `result` is `taken`, `held-by-another-copy` or `redis-down` |
| `job.lease.renewal.failures` | Times a running job could not keep its lease, with the tag `job` |
| `job.failures` | Runs that failed, with the tag `job`. For the rates: also when the provider sent no usable rate |
| `exchange.rates.invalidation.failures` | Fetches after which the copies in Redis could not be deleted |
| `exchange.rates.age` | Time since the provider published the oldest rate of the last save, in seconds. A copy sends it from its first save on |

| Metric of the ledger | What it is |
|---|---|
| `ledger.requests` | Requests that got an answer, by `call`, `request`, `outcome` and `reason`. A repeat counts again |
| `ledger.requests.unanswered` | Requests whose caller got no answer, by `reason`: `not_the_writer`, `queue_full`, `caller_gone`, `not_saved`, or `failed` when the app itself failed on the call. A request that got its answer after its caller had gone is in both |
| `ledger.queue.size`, `ledger.queue.duration` | How many requests wait, and how long each waited before its batch |
| `ledger.batch.size` | How many requests are saved together. Each batch counts once, also one that fails |
| `ledger.batch.failures` | Batches that were not confirmed as saved, by `reason`. The database can have one all the same, when only its confirmation failed. The repeat then finds it. After `request_failed`, `balance_changed` and `save_failed` the requests are saved one at a time, and one that then fails alone is not counted. After `connection_lost`, `lock_lost` and `java_error` the instance stops being the writer |
| `ledger.save.duration` | How long a save took, by `result`: `saved`, `refused_by_check` or `failed`. The requests that are saved alone are in it too |
| `ledger.writer.active` | 1 for the writer and 0 for the others, so the sum is normally 1. While the writer changes it can be 0 or 2 for a short time. An app sends for the last time when it begins to stop. So the last value of a writer that stops is 1, and what it saves after that is in no metric |

| Metric of the requests to the ledger or to a bank | What it is |
|---|---|
| `transfer.requests.oldest.age` | How long the oldest request waits, by `request`, or 0. Every `scheduler` reads it from the database, so it is there when the consumer is down |
| `transfer.requests.duration` | Only for the ledger: how long a request waited for its answer, by `request`, and `first` when it was the first of its transfer |
| `transfer.requests.exhausted` | Messages whose last try got no answer, by `request`. The job of `scheduler` takes these over |
| `transfers.oldest.age` | The oldest transfer that waits for no request, by `state`: `due` is how long ago its payment date began, for a scheduled one that is not sent |
| `transfer.requests.overdue` | Requests that wait for longer than their limit, by `request`. Every `scheduler` reads it from the database. Above 0, a person has to look |

| Metric of an app that calls the ledger | What it is |
|---|---|
| `ledger.calls` | What the app got from the ledger, by `call` and `result`. `Record` has `recorded`, `refused`, `error`, `no_answer` and `breaker_open`. `Confirm` counts for each request that it asks for, and has `recorded`, `refused`, `missing`, `error` and `no_answer`. The reads `FindBalances`, `FindPostedBalances` and `FindEntries` have `answered`, `error`, `no_answer` and `breaker_open`. With `breaker_open` no call was made |
| `ledger.breaker.open` | 1 while the app does not call the ledger, or only tests it, and 0 when it does. `target` is `writer`, `reader` or `posted_balance` |
| `proxy.breaker.open` | 1 while an app with `bank-client` does not call the proxy of a bank, or only tests it, and 0 when it does. `target` is the bank |

| Metric of the proxy of a bank, every 10 seconds | What it is |
|---|---|
| `bank.breaker.open` | 1 while an instance does not call the bank, or only tests it, and 0 when it does. `target` is the host of the bank. While it is 1, no payment is sent and no status is asked, so the log says nothing about single payments |
| `bank.payments.oldest.age` | How long the oldest payment without a result has been in the proxy, or 0. Every instance reads it from the database. It is no number without the database |
| `bank.messages.oldest.age` | How long the oldest message of the bank waits to change its payment, or 0. Every instance reads it from the database. It is no number without the database |
| `bank.payments.overdue` | Times that a payment passed 30 minutes or 12 hours without a result. The log has an `ERROR` with the payment |
| `bank.answers.rejected` | What the bank said that does not fit the payment: another payment or amount, another result than the final one, or a message with "paid" after a message with "failed". The log has an `ERROR` with the payment |
| `bank.calls` | How long a call took, by `call`: `send`, `find_status` or `request_cancellation`, and by `result`: `answered` or `no_answer` |
| `bank.sends` | Payments that went to the bank, by `number`: 1, 2 or 3. Many with 2 or 3 mean that the bank loses payments |
| `bank.payments.results` | Payments with a final result, by `status`, and by `cancelled_by`: `CUSTOMER`, `TIME_LIMIT`, `BANK_UNAVAILABLE`, `NOT_FOUND`, or `nobody` |

A counter of the proxy goes up just before the database confirms the change. When that fails, the change is made again, and is counted twice.

**The real ledger in the tests of another app**: `LedgerAppRunner`, a test fixture of `ledger-service`, starts the writer and the reader from the jars that
are deployed. Each has a process of its own, and the tables are in the database `ledger` of the PostgreSQL of the tests. A module applies `gradle/ledger-apps.gradle` for it.
The apps stop when the tests end, also when these are killed. A test opens accounts with `openAccount`, and ends with `booksAreRight`.

**Circuit breaker**: when half of the last 20 calls to the ledger got no answer, the app stops calling it, so nobody waits for a ledger that is
down. After 1 second for the writer, or 10 for the reader, it lets 3 calls through. When fewer than half of them fail, it calls the ledger again.
When it stops calling, and again before these calls, it drops a lost connection, so the next call opens a new one. By itself, gRPC waits up to
2 minutes between its tries. The calls to a proxy do the same.
A refusal or an error is an answer, so it does not count. A ledger with too much to do counts as one without an answer: when the queue of the writer is
full, or too many reads of the posted balance run at once. The writer, the reader and the reads of the posted balance have a breaker each. A
payment that was not sent has no answer yet, as when the ledger does not answer. Each instance of an app has breakers of its own, in memory. The job
that asks what became of a request has none: it calls seldom, and has to see when the ledger is back. The settings are `ledger.client.breaker.*`.

The proxy of a bank has the same breaker, with a wait of 15 seconds. It asks the breaker before it takes a payment from the database. So while the bank is down, no payment is saved as sent, and none is
asked about: 300,000 open payments would only make a queue. A payment that has waited for 10 minutes by then is not sent any more. Once the bank is back, the proxy asks for its status, and when the bank
does not have it, the payment is `CANCELLED` with `BANK_UNAVAILABLE`. The settings are `bank-proxy.breaker.*` and `bank-proxy.stop-unsent-after`.

**Waiting requests**: a transfer can wait for the ledger to move its money. `transfer-consumer` gets a message, reads the transfer, and
asks the ledger for what it waits for at that moment, so an old message or a second one does no harm. Two instances can ask at the same time: the ledger
does it once, and only the first answer changes the transfer, under the lock of its row. An answer counts only while the transfer still waits for that request. When a bank sends money back during the
call, the return is kept, and follows. What each answer means:

| Answer | The transfer | The message |
|---|---|---|
| recorded | goes to its next state | done |
| refused, only for `PAY` and `SEND` | is `REJECTED`, with `AM04` for too little money, or `AB03` when it was given up | done |
| an error, such as a wrong order, or a later request that is refused | keeps waiting, with an `ERROR` in the log | done, because a repeat gets the same answer. The job below sends the request again while the ledger does not have it, and closes a first one after 15 minutes |
| none in time | keeps waiting | tried again later |

A customer who creates a transfer gets `201` with the waiting transfer in the last two cases. A first request that is younger
than 5 seconds is left to the call of the customer that made it. One that is older than 15 minutes is left to the job below.

**Manual confirm**: a transfer whose request has waited for 5 minutes is in manual confirm. The customer still sees `IN_PROGRESS` or `SCHEDULED`. A job of
`scheduler` runs every 5 minutes, and asks the ledger what it has for these requests, up to 100 in one call. No transaction is open during the call, and an answer is
saved only if the transfer still waits for that request. Two instances at once do no harm, so the job also runs without Redis.

| The ledger | What the job does |
|---|---|
| recorded or refused it | saves the answer, as `transfer-consumer` does |
| took the money for a payment that a bank has to send today, and it is older than 15 minutes | saves that the transfer waits for `RETURN`. `transfer-consumer` gives back the money and the fee, once, and the transfer is `REJECTED` with `AB03`. A payment to one of our accounts stays: the receiver has the money. So does a scheduled one, which has time until its day |
| does not have it | saves the transfer again as it is, so Debezium sends it and it gets 3 new tries |
| does not have it, and it is the first request of the transfer and older than 15 minutes | the ledger closes the request in the same transaction, so a call that is still on its way is refused. The transfer is `REJECTED` with `AB03`, and no money was taken |
| answers with an error | keeps it waiting, with an `ERROR` in the log |
| does not answer for one request | goes on with the others |
| does not answer the call | ends the run. The next one asks again |

A person has to look at a request that takes money after 21 minutes, and at one that records a result after 11: its limit of 15 or 5 minutes, and 6 more so that the job
had its turn. Each run starts with counting them and writes the number in one `ERROR`, so a ledger that is down does not hold up the report. The settings are
`manual-confirm.*`.

**Waiting for a bank**: a transfer whose money is in transit waits for `SEND_TO_BANK` until the proxy of its bank sent the payment, and then for `RESULT`. `transfer-consumer` gives the payment to the proxy,
with the name and the address of the sender, and asks it again when the proxy sends a message about it. A message is only a hint: what counts is what the proxy answers then. Each call names its bank, so a proxy at a wrong address refuses it. The first final answer changes the
transfer, under the lock of its row, and a later one finds nothing to do. No transaction is open during a call. What each answer means:

| The proxy | The transfer |
|---|---|
| saved the payment, and did not send it | keeps waiting for `SEND_TO_BANK` |
| sent it, or tried to | waits for `RESULT` |
| says that the bank paid | waits for `DELIVER` |
| says that the bank did not pay | waits for `RETURN`, and ends as `REJECTED` with the reason of the bank |
| cancelled it because the customer asked | waits for `RETURN`, and ends as `CANCELLED` |
| cancelled it for another reason | waits for `RETURN`, and ends as `REJECTED`: `AB03` for the time limit, `AB07` when the bank was down, `AB06` when the bank never had it |
| says that the bank refused to cancel | keeps waiting, with `cancellation` as `REJECTED` |
| does not answer | keeps waiting, and the message is tried again |
| answers with an error, is the proxy of another bank, or does not know a payment that it said it sent | keeps waiting, with an `ERROR` in the log for a person. This answer moves no money. The proxy is asked again, and a later result counts as usual |

Three jobs of `scheduler` run every 5 minutes. They also run while the ledger is down, and the first two are there once for each bank:

| Job | What it does |
|---|---|
| results | Asks the proxy about each transfer that has waited for 5 minutes, up to 100 in one call. When the proxy does not have a payment, the transfer is saved again as it is, so `transfer-consumer` sends it. After 10 minutes of `SEND_TO_BANK` it is not sent any more: the job asks the proxy to cancel it, and the money goes back only when the proxy says `CANCELLED`. While a customer waits for a cancellation, it asks for that instead |
| returns | Takes the money that the bank sent back after it had paid. It saves the return, and then confirms it to the proxy, which lists it until then. Another amount than the bank got, or an unknown transfer, is an `ERROR`, and is not confirmed |
| overdue | Counts the transfers that wait for `SEND_TO_BANK` for more than 10 minutes or for `RESULT` for more than 30, and writes the number in an `ERROR` |

The settings are `bank-payment.*`.

**Reasons**: `transfer-service/src/main/resources/iso20022/` has the ISO 20022 lists for rejections and returns, a code and its text per
line. They are read once, at the start, and stay in memory. The table keeps only the code.

**Transactions**: `sendScheduled`, `cancel`, `carryOut` and `saveResult` on `TransferService`, and `saveAnswer` and `saveReturn` on `BankPaymentService`, each
open one with `database.inTransaction`. `create` opens two: one saves the transfer, and one saves the answer of the ledger. `sendScheduled` saves the price of the day together with what the transfer waits for. The exchange rate is read before a
transaction opens, and neither the ledger nor a proxy is called inside one. Everything inside the block is saved together or
not at all. The block receives a `DbTransaction`, and every method that locks or writes takes it as a parameter, so
none of them can be called outside a block. There are two exceptions, saving a quote and saving exchange rates. Each is one
insert that moves no money, so there is nothing to save together with it. The rates do not depend on each other: when some are saved
and others not, the next run saves a full set again. The architecture test names both methods.

**Failure**: a bad body stops at the controller. A broken rule throws from the model, the transaction rolls back, and
the handler answers. Nothing is stored for a refused request, except a transfer with too little money: that is saved as `REJECTED`. When the ledger does not answer, a new transfer is saved and keeps waiting, and a request
for an account or a quote gets `503`, because it cannot be answered without the balances.

**Ledger checks**: the API tests run with the two real apps of the ledger. After each test, `cleanup()` in `ApiSpecification` checks that the books of the ledger add up, and that
both sides agree: for every transfer that does not wait, the ledger moved exactly the money that its status says (`LedgerComparison`). `LedgerSpec` checks the statement after each step of a transfer.
`LedgerDownSpec` shows what customers get while nothing answers for the ledger.

**Slices**

1. Quote, create and read a transfer, with keys and errors (R1 to R4, R12)
2. The results of a bank and the ledger, with duplicates and early returns (R5 to R9, R13, R14)
3. Requests at the same moment, and a restart (R10, R11)
4. The route, the fee and conversion, inside and through a bank (R15 to R17, R19, R22, R23)
5. Payment details, reasons and the payment date (R24 to R29)

**Questions, with the answer taken**

1. Does a failed request use up its key? A quote request does not. A transfer with too little money uses up its quote: a customer who adds money
   asks for a new quote (R12).
2. Is a second final result an error? The proxy keeps the first one. The same again changes nothing, and another one calls a person
   (R13).
3. Does a replay show the transfer as first created, or as it is now? As it is now, with `201`.
4. Does a bank's return give the fee back? No: we did the work of the transfer (R19). A rejected transfer
   costs nothing.
5. Does a quote check the balance? No: it holds no money, so only the check on the transfer can be trusted.
6. When is the money of a later payment taken? At once. The customer cannot use it until then, and the
   payment cannot fail on the day for lack of money (R28).

## Decisions

| Decision | Standard pattern, who uses it | We do | We leave out, and when it would matter | Sources |
|---|---|---|---|---|
| Two requests for one transfer at once | A unique key, and a lock on the row where a key cannot decide it (PostgreSQL docs) | The quote id is unique, so the second insert waits for the first and saves nothing. A change of a transfer locks its row, then checks and writes. Balances have no row lock: one writer changes them | Retrying on version conflicts, better when one row has many writers | [PostgreSQL](https://www.postgresql.org/docs/current/explicit-locking.html) |
| Price before payment | The quote is a resource of its own, and the transfer names it (Wise, Airwallex) | A `quotes` table, and one transfer per quote | Several transfers from one quote, once a customer pays many people at one rate | [Wise](https://docs.wise.com/api-docs/api-reference/quote), [Airwallex](https://www.airwallex.com/docs/payouts/transfers/create-a-transfer.md) |
| Duplicate create | Client key, stored with the result; other parameters are an error (Stripe) | Account and key unique together, body compared with the stored quote, without what we filled in for its `omitted_fields` | A scope per calling service, once callers log in. Key expiry, once the table grows. Stripe v1 also replays failures; v2 retries them, and we follow v2 | [Stripe](https://docs.stripe.com/api/idempotent_requests) |
| Duplicate message of a bank | Log the event id, skip logged ones (Stripe) | The proxy saves the message under its id and answers. A worker changes the payment, and marks the message as processed in the same transaction | More workers for each instance, when messages wait | [Stripe](https://docs.stripe.com/webhooks) |
| Events out of order | The receiver must not depend on order (Stripe) | Remember an early return on the transfer, apply it once the payment is delivered. A message about it says only that something changed, and the proxy is asked | A general event buffer, when more than one type can come early | [Stripe](https://docs.stripe.com/webhooks) |
| Recording money | Double entry: every transaction balances to zero (Square, TigerBeetle) | Two entries for each movement that add up to zero, with `bank_clearing_<bank>` as the outside | A stored clearing balance, once it is read often. Matching the clearing account to the bank's statement, once the bank sends one | [Square](https://developer.squareup.com/blog/books-an-immutable-double-entry-accounting-database-service/), [TigerBeetle](https://docs.tigerbeetle.com/concepts/debit-credit/) |
| Reserving money | Two phases: a pending transfer is later posted or voided (TigerBeetle) | The money moves to `in_transit`, and leaves it once: to the receiver, or back | Delivering a part, once the bank can settle part of a transfer | [TigerBeetle](https://docs.tigerbeetle.com/coding/two-phase-transfers/) |
| Undoing posted money | Posted entries never change; a second, reversing transaction undoes them (Modern Treasury) | A return adds a transaction the other way | Several returns of one payment, once the bank can return part of a transfer | [Modern Treasury](https://docs.moderntreasury.com/ledgers/docs/transaction-status-and-balances) |
| Available balance | Posted minus pending money out (Modern Treasury) | Stored, and posted is available plus what is in transit | Money in transit that comes back by itself, when the bank may never answer | [Modern Treasury](https://moderntreasury.com/journal/how-to-think-about-ledger-balances) (search summary only, unchecked) |

## Assumptions

R11 to R14 and R19 above. Also: a transfer is at most 10,000,000,000.00, which fits the database columns also after
conversion. A currency is one of the `Currency` enum, and an amount is a JSON number above zero.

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

- **Both banks are fictional.** A real bank needs an app like `fictional-bank-proxy`, with the format and the signature of that bank.
- A completed transfer between our accounts cannot be refunded. That is for our own staff, so it needs an admin API with
  a login. The ledger needs a request for it.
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
- A new currency needs a line in `Currency`, and its rates.
  A new bank needs a line in `Bank` and a clearing account in the ledger. A
  start-up check could refuse to run when one of these accounts is missing.
- Quotes that nobody uses stay in the table. Delete expired ones once it grows.
- **The API accepts anyone.** Before real use, add a login to its endpoints. Only the messages of a bank to its proxy have a signature.
- The statement has every entry, as the task asks. The app reads it from the ledger 500 at a time, but answers with all of them. The API needs pages, and at 100 times the data it breaks first.
- No request opens a balance in a new currency. Until then a currency that the account does not hold is refused.
- A JSON number sent as `counterparty` or `accountId` is read as text instead of refused.
- Idempotency keys and the message ids of a bank are kept forever. Give them an expiry once the tables grow.
- Run the checks from `cleanup()` on the live data on a schedule, and alert on a difference.
- A request that creates a customer and opens its balances.