# Walk-through

A guide to the code: what to read first, then questions about the design with their answers.

## Reading order

Paths are under `src/main/java/com/example/transfers/` of the module `core` unless they say otherwise. `apis/` and
`exception/ApiExceptionHandler.java` are in `transfer-service`, `DueTransferJob` is in `scheduler`, `WaitingTransferHandler` in `transfer-consumer`,
and `ExchangeRateJob` is in `exchange-rates`. `Currency` is in `ledger-model`, and `LedgerClient`, `AccountBalance` and `LedgerEntry` are in `ledger-client`. `Database` and `DbTransaction` are in `database`.

1. `flyway/transfers/V1` to `V25`: the six tables, the constraints that hold when code is wrong, and the
   publication that says which transfers wait.
2. `models/quote/TransferOrder.java`: what the customer asked for; two equal orders are the same request.
   `Counterparty.java` is one of our accounts or someone outside, which decides the route. `Price.java` and
   `Quote.java`: what it costs, and until when.
3. `models/account/AccountRow.java`, `Account.java`: what we know of an account, and the same with its balances from the ledger.
4. `ledger-client`: `LedgerClient.java` is all that the apps can ask the ledger, and `LedgerAnswer.java` all that it can answer.
   `clients/LedgerRequestMapper.java` in `core` says what a waiting transfer asks.
5. `models/transfer/Transfer.java`: what all transfers share. `start` turns a quote into one, and picks the route.
   `CompletedTransfer.java` and `BankTransfer.java`: where it leads. One record per state, with only its legal moves.
6. `models/transfer/WaitingTransfer.java`, `FirstRequest.java`: a transfer that has asked the ledger, and what it becomes with the answer.
7. `database/Database.java`, `DbTransaction.java`: the transaction block, and the proof that one is open.
8. `services/account/AccountServiceImpl.java`: our row first, then the balances or the statement from the ledger.
9. `services/quote/QuoteServiceImpl.java`: check the key, price the order, insert the quote. The settings are in
   `models/quote/TransferRules.java`, and the rate comes from
   `services/exchangerate/`.
10. `services/transfer/TransferServiceImpl.java`: create from a quote, send a scheduled one, cancel one, and ask the ledger for what a transfer waits for.
    `services/bankevent/BankEventServiceImpl.java`: what a bank reports, saved once, with what it asks the ledger.
11. `ledger-service`, `models/ledger/Bookkeeping.java` and the requests next to it: which money each request moves.
12. `repositories/`: one interface per entity, with its SQL in the `Impl`. `ForUpdate` in a name means that it locks a row. A unique constraint accepts an idempotency
    key once, and the id of a bank event.
13. `apis/`: controllers, and the request types that check the input.
14. `exception/ApiExceptionHandler.java`: which failure becomes which HTTP status.
15. `bank-proxy`, `models/payment/Payment.java`: what a payment at a bank can become, and what follows from each answer.
    `services/payment/PaymentServiceImpl.java` saves a send before the call, and `clients/BankClient.java` makes it.
    `fictional-bank-proxy`, `clients/FictionalBankMapper.java`: all that an app for one bank adds.
16. `src/test/groovy/.../TransferServiceSpec.groovy`, `BankTransferSpec.groovy`, `LedgerSpec.groovy`, the `cleanup()`
    in `ApiSpecification.groovy` with `BothSides.groovy`, then `SimultaneousRequestsSpec.groovy`: the proof.

## Questions

**Why this structure and not one class per endpoint with SQL inside?**
The rules of what a transfer can become run with plain values, no database. `BankTransferSpec` checks 19 event histories that way.
`RecordSpec` in `ledger-service` checks the money, with a real database. The service holds only the order of the steps and the transaction.

**How does the service know where to send the money?**
The counterparty is one of our accounts, with an `accountId`, or someone outside, with a name, an account number and a
bank. To an account of ours the money moves inside. To someone outside the bank of the sending account sends it. The
caller says who receives it, never how.

**What if an account id of ours does not exist?**
It is `404`, and no money moves. It is never sent to a bank as a name.

**Is a payment for today instant?**
To one of our accounts, yes: it moves when the transfer is created. To someone outside the money leaves the sender and the transfer is
`IN_PROGRESS` at once, but it arrives when the banks are done. We learn that from the bank's `SETTLED`.

**What if the bank does not answer?**
It may have the payment or not, so the proxy asks before it does anything else. It saves each send before it makes the call, so this also
holds after a crash. It asks 3 minutes after the send, and sends again, with the same id, only when the bank does not have the payment. After 3 sends
it only asks, every 5 minutes. After 30 minutes and after 12 hours, an error in the log tells a person. `InstanceSpec` kills an
instance during a call, and `SendToBankSpec` has every kind of answer.

**What if two instances of the proxy take the same payment?**
They cannot. Each takes a payment for 60 seconds, in its row, and a second one skips that row. A call can run for 42 seconds at most after its send is saved, so it is over before
another instance may take the payment. The app does not start with settings that break this. An answer that comes later still changes nothing.

**What happens with a payment date next week?**
The money leaves the sender, and the transfer is `SCHEDULED`. A job looks every minute for transfers whose date has
come, locks each one, and decides what happens if it is still `SCHEDULED` and waits for nothing. When the rate fell too far, it waits with `Return` on both routes. Otherwise a bank gets it then,
and inside it waits with `DeliverInside`. `transfer-consumer` asks the ledger to move the money of those that wait. Two copies of the scheduler can run the job at the same
moment: the second waits for the lock and then finds that it is decided.

**The rate changes again before the money has moved. Which one counts?**
The one of the decision. The price is saved in the same transaction as the request, and the job skips a transfer that waits. So a request that is tried
three times always moves the same amount.

**What if the exchange rate moves before that date?**
Without a limit, nothing: the price of the quote stays. With `maxRateChangePercent` set to 5, a quote at 0.92 is sent
at any rate of 0.874 or higher, at the rate of the moment it is sent. That is on the payment date, or later after an
outage. Below it, the transfer is `CANCELLED` and all the money is free again, also the fee. A better rate is good for
the receiver, so it never cancels. A very small amount can be cancelled within the limit, when it would round down to
nothing: 1.09 dollars is 1 yen at a rate of 0.92, and less than 1 yen at 0.90.

**What if the customer cancels on the payment date, at the same moment?**
Both lock the row of the transfer, so one waits for the other. When the cancellation is first, the transfer waits for `RETURN`, and the job skips it.
When the job is first and sends the payment, it is too late, and the customer sees `REJECTED`. When the job finds that the rate fell by more
than the limit, the money is already on its way back, so the customer sees `ACCEPTED` once it is there.

**Does the limit count for a payment of today?**
No. The customer uses the quote within its 30 seconds and gets exactly its price, as at Airwallex and Thunes. The limit
is for the days between the quote and a later payment date. A quote for tomorrow that is used just after midnight is
still valid, so it also keeps its price.

**Why does only one currency move at first?**
The dollars to send are known, the euros to pay out are not. So the dollars leave at once, and the ledger hears the amount in euros
when it delivers the money. No ledger entry ever has to change.

**Why take the money before the payment date?**
The customer agreed to a payment, and we make it. Otherwise the money could be gone on the day. The cost is that
the customer cannot use it until then.

**Why are the reason codes a file and not an enum or a table?**
ISO adds codes, and a new one must not stop an event about money. The code is stored as the bank sent it, and the file
only explains it. The file is read once, at the start, because it changes only with a release. A rejection and a return
have a list each, because ISO keeps them apart.

**Why a folder per layer, with a folder per entity inside?**
The path says what a class is and what it is about, and one rule can check it. The cost is that a change to one entity
touches a folder in each layer. Folders per feature would keep those together, but here one transfer uses five
entities, so there would be only one feature.

**Why does a service use only its own entity's repository?**
The rules for saving an entity then live in one place. `BankEventService` saves the event, and asks `TransferService` to save the transfer, in the same
transaction.

**Why does every service and repository have an interface?**
A caller then depends on what a class does, not on how. The `Impl` classes are package-private, so nothing outside
their package can name one. For repositories this keeps SQL away from the rules. For services it is a consistent
boundary; with one implementation each, the cost is one more small file per service.

**How do you know a service uses only its own repository?**
Architecture tests fail the build when a service class uses more or less than one repository, or one that belongs to
another entity. Another entity is reached through its service.

**A controller has the whole service. Can it change a balance?**
Not directly. Only the ledger changes a balance, and `TransferService` asks it only for what a saved transfer waits for. An architecture test also keeps controllers from opening a
database transaction.

**Why do all entries add up to zero, and how is that tested?**
Money that leaves one account arrives in another, so each movement has a minus on one side and the same plus on the
other. A sum that is not zero means money appeared or vanished. The ledger builds both entries from one transaction. After every API test, also those with 20 requests at
once, `cleanup()` checks the whole database of the ledger: each transaction has its two entries, and each balance is what its entries say.

**The sum is zero. Can the ledger still be wrong?**
Yes. Entries on the wrong customer, or for the wrong amount, still add up to zero. So `cleanup()` also compares both sides: `BothSides` works out from each
transfer what every account must have more or less, and looks for exactly that in the ledger.

**What does a customer see of a transfer of 300 with a fee of 3?**
The statement has `Sent` with -300 and `Fee` with -3, from the moment the money left the available balance. `SETTLED` adds nothing to it: the money goes from `in_transit` to
the bank, and the customer has no part in that. Only the posted balance goes down then.

**Why is the clearing balance not stored?**
Every transfer through one bank uses the same clearing account, and nothing checks its balance before a payment. Add up its entries when the balance is needed.

**Why store the balances when the ledger already explains them?**
Each payment checks the available balance. Reading one row costs the same with ten entries or ten million. The ledger saves the balance and the entries in one transaction, so
they cannot differ.

**Why is a balance a row of its own, and not a column of the account?**
An account can hold dollars and euros. With one row per currency, the money of one is never spent as the other, a new
currency is a new row, and a payment in dollars does not wait for one in euros.

**One account sends and receives in the same transfer. What happens?**
It is an exchange: 100.00 dollars leave its dollar balance and 92.00 euros arrive in its euro balance, through our
exchange account. It is the same request and code as for two accounts. In one currency it is `422`: nothing would
move.

**One balance gets thousands of payments. Does this scale?**
Yes, up to what one writer can save. It takes all payments that wait and saves them together, up to 500 at a time, so a busy balance is as fast as many quiet ones.
No payment locks a row to keep others away. [ADR 0002](.specs/ledger-service/adr/0002-one-writer.md) has the numbers.

**Two requests each ask for the last 300. What happens?**
A quote reserves nothing, so both get one. The writer of the ledger takes the two transfers one after the other. The first gets the money, and the second is refused: `422`, and its transfer is `REJECTED`.

**What is the idempotency key scoped to?**
The sending account, on creating a quote. Callers choose their own references, so two of them can pick the same one,
and both quotes are real. Amount, both currencies and counterparty are compared, not part of the key. If they were
part of it, a retry with a changed amount would give a second quote instead of `422`.

**The repeat leaves out the payment date. Is it the same request?**
Only when the first one left it out too. No date means today, so after a first request for next week it asks for something
else, and gets `422`. The quote stores the date we filled in, and `omitted_fields` says that the customer did not send it. So a
repeat without a date still matches after midnight. The received currency and the limit on the rate work the same way.

**Two services send for the same account with the same reference. What happens?**
They clash: the same body looks like a retry, and another body is `422`. The key then needs the calling service in its
scope. That identity must come from its login, never from the request body, and this task has no login.

**Two copies of one quote request arrive at the same moment. What happens?**
Both insert with the same account and key. The unique constraint lets one in, and the other gets a
`RequestInProgressException` from the repository, which is `409`: send it again. The lookup at the start then finds the
first quote and returns it, without a new price. No lock is needed, because a quote moves no money.

**Where does a transaction start and end?**
At each `database.inTransaction` block: two for `create` on `TransferService`, one for `sendScheduled` there, one for `cancel`, one for `carryOut`, which saves the answer of the ledger as the second one of `create` does,
one for `saveAnswer`, with which the job of `scheduler` saves each answer, and one for `receive` on `BankEventService`. An exception inside the block rolls everything back.

**Why has saving a quote no transaction?**
It is one insert, and one statement is already saved whole or not at all. A block is for several writes that belong
together, or for a lock. A quote has neither.

**What stops someone from locking or writing outside a transaction?**
The compiler. Every such method takes a `DbTransaction`, and only `Database` can create one, inside a block. An
architecture test makes sure that a new repository method that locks or writes takes one too. Java cannot stop code
from keeping the object after its block ends, as Rust would, so it must not be stored in a field.

**Why is each transfer state its own type?**
An illegal move then does not compile: `Rejected` has no `settle` method. Each method also names where it leads, such
as `Returned giveBack()` on `Settled`. The state and the event come from a row and a request, so `apply`
still decides at run time. The `switch` in `BankTransfer.apply` has no `default`, so a new state or event
does not compile until every case is written.

**What is a `WaitingTransfer`?**
A transfer that asked the ledger to move its money and has no answer yet. Its records are
`Pay`, `Send`, `DeliverInside`, `Deliver` and `Return`. `recorded` says what the transfer becomes when the ledger did it. Only `Pay` and `Send`
have `refused`, because every later request moves money that we have already. A bank event for a waiting transfer is
refused, except a return while `Deliver` waits: it is kept, and follows. A transfer that waits for a bank and not for the ledger is a `WaitingForBank`.

**A bank reports `SETTLED`. When does the money move?**
`receive` saves the event, and the transfer waits with `Deliver`. The bank gets its `200` then. `transfer-consumer` gets a message, asks the
ledger to deliver the money, and then makes the transfer `SETTLED`. The bank does not wait for the ledger, and its event is never lost: it is
saved together with what is still to do.

**Why is a new transfer saved before its money moves?**
The ledger is an app with a database of its own, and no transaction covers both. So `create` first saves the transfer as
waiting, then asks the ledger, and then saves the answer. When the app stops in between, the row says what is still to do, and
`transfer-consumer` asks again. The ledger does each request once, so asking twice never pays twice.

**The ledger does not answer. What does the customer get?**
`201` with the transfer, `IN_PROGRESS` or `SCHEDULED`. The money may have moved or not, so the app must not say that it failed. Our own row says `PENDING`, because nobody
confirmed the money yet, or `SCHEDULED` for a later day. `transfer-consumer` asks again, and the transfer then goes on, or
becomes `REJECTED`. An account or a quote gets `503`, because it needs the balances to answer.

**The ledger answers with an error. Why does Kafka not send the message again?**
The ledger gives a repeat the same answer. An error means that our two sides disagree, such as a delivery of money that was never sent. The transfer keeps waiting, so no money
is lost, and the `ERROR` in the log calls a person. The job below sends the request again every 5 minutes while the ledger does not have it, so the transfer goes on once a
person has solved the cause. Until then each try writes the `ERROR` again. A new transfer does not wait that long: the job closes it after 15 minutes.

**Nobody gets an answer from the ledger for a long time. What becomes of the transfer?**
A job of `scheduler` asks every 5 minutes what the ledger has for each request that has waited for 5. When the ledger recorded the payment and only the answer got lost, the
transfer moves on. After 15 minutes that is too late for a payment that a bank has to send today: its money goes back, and the transfer is `REJECTED`. One for a later day stays `SCHEDULED`. When it never got the payment, the job sends it again. After 15 minutes the ledger closes a payment that it does not have, and the transfer is
`REJECTED`. Only looking is not enough: the first call could still arrive after the look, and take money for a transfer that we reported as rejected.

**The proxy of a bank does not answer. Can the money go back while the bank pays?**
No. The money goes back only when the proxy says that the payment is cancelled or was not paid, and the proxy says so only after its bank confirmed it. Without an answer the transfer
waits, `transfer-consumer` tries again, and a job asks every 5 minutes. A person is called when that takes too long.

**A bank reports a return while the ledger is being asked. Is it lost?**
No. The answer is saved into the row as it is then, under its lock, and not into the copy from before the call. So the transfer becomes `SETTLED` and waits for the return.

**A customer has too little money. Why is that transfer saved?**
The decision has to stay the same however often the quote is sent. The transfer is `REJECTED` with `AM04`, the first request gets
`422`, and the same quote returns that transfer from then on. A new try needs a new quote.

**Can code still build a wrong state by hand?**
Yes. Record constructors are public here, so `new BankTransfer.Settled(...)` compiles anywhere. Only the moves in
`BankTransfer` and `TransferRow.toTransfer`, which reads a stored row, are meant to use them.

**What is checked before a bank event changes anything?**
In `BankEventService.receive`, in this order: the transfer exists (`404`), this bank sends it (`404`), the event id is
new or repeats the same event (`409` otherwise), and the state allows the change (`409`). Each of these `409` is logged as an
error, because the bank and we then disagree about real money. An event that comes before the ledger has taken the money of a payment of today is `409` too, with a warning:
nothing is wrong, the bank was only too early. Nothing is saved, so the same event counts when it is sent again.

**Why has a bank event a service of its own?**
Listening to banks is another job than making transfers. `BankEventService` decides if an event counts, and
`TransferService` saves the new state in the same transaction. It moves the money later, when `transfer-consumer` asks for it.

**Why is the event id saved in the same transaction as its effect?**
Its effect is what the transfer waits for. Saved before, a crash loses that, and the bank's retry is skipped. Saved after, a crash in between leaves the
transfer waiting and the event unknown. The bank's retry then gets `409` and an error in the log, although nothing is wrong.

**Why look for the event id first, when the constraint refuses it anyway?**
A repeat must answer `200`, and after a failed insert PostgreSQL refuses every other statement of the transaction. The
lock on the transfer makes the look safe: two copies of one event run one after the other. Only the same id for two
transfers at one moment gets past it. The constraint then stops the second one, with `409`.

**A `RETURNED` comes first. Where does it wait?**
The transfer becomes `ReturnedEarly`, stored as `IN_PROGRESS` with `return_received`. The money stays in transit. After `SETTLED`
the transfer waits with `Deliver`, which gives the bank the money, and then with `Return`, which takes it back. In between it is `SETTLED`.
So the statement shows the money going out and coming back.

**Why is `REJECTED` refused after an early `RETURNED`?**
Only settled money can come back, so the return proves the bank settled the transfer.

**Can two transactions deadlock?**
No. A new transfer is saved in a transaction that locks only its quote. What saves an answer of the ledger locks the transfer with its quote, and nothing else. A bank event locks only its transfer with the quote, and then inserts one event id. When
another event has the same id at that moment, it waits for that one, which needs no more locks. A quote only inserts its own row. No balance is locked, and the ledger is never asked while a lock is held.

**What does it cost?**
A quote is three statements: look up the key, read the account, insert the quote, and one read of the ledger for the currencies. Between our accounts
it also reads the receiver, once here and once in the ledger. A new transfer is five statements and one call: lock the quote, look for an earlier
transfer, insert the transfer, ask the ledger, lock the transfer, update it. An event is four: lock the transfer, look for
the id, insert the event, update the transfer. For its money, `transfer-consumer` reads the transfer, asks the ledger, locks the transfer and updates it. None of these grows with the data. A statement is O(entries of
the account), 500 in each call to the ledger.

**What input breaks it?**
A very long ledger, because it is returned whole. A forged event, because nothing checks who sent it. A lock held
longer than 2 seconds gives a `500`.

**How do you add another bank?**
Write its request record in `apis/bankevent`, with its own fields and statuses and a `toEvent` that turns them into our
`BankEvent`. Add its name to `Bank`, and its address to the controller. The state rules, the ledger and the tables stay
as they are. The `switch` in `toEvent` has no `default`, so every status of that bank needs an answer.

**Why does `toEvent` return an `Optional`?**
Banks report at different levels of detail. North Bank also sends `RECEIVED` and `PROCESSING`, which move no money.
They are `200`, so the bank does not send them again, and their reference is not looked up and
nothing is stored. A wrong reference is `404` once the bank reports a step that moves money. A status that we do not
know is `400`: it might be about money, so it must not disappear without a sign.

**Can one bank report on a transfer of another?**
No. A quote stores the bank of the account, and `sentThrough` runs before the event is recorded. The wrong bank gets
`404`: to that bank the transfer does not exist. So does every bank that reports on a transfer inside. If the account
later moves to another bank, its old transfers still belong to the old one. This trusts the address that the event came
in on, so each address must check its bank's signature before real use.

**Why is the event id unique per bank?**
Each bank makes its own ids. If two banks both send `evt_1`, one key would skip the second event and lose its money
change.

**A bank reports something new that no state handles. What changes?**
If it means the same as an event we have, only that bank's `toEvent` changes. If not, add it to `BankEventType`. The
`switch` in `BankTransfer.apply` stops compiling until each state that accepts events has a case for it. Write the
method on the states it is legal from, and a new state if it needs one. If it gives the money back and the
transfer may end as `REJECTED`, it returns a `WaitingTransfer.Return`, and the services, tables and controller stay as they are. If it moves money in a
new way, it needs a `WaitingTransfer`, a `LedgerRequest` with its case in `TransferRow.toTransfer` and in `LedgerRequestMapper`, a request that the ledger
knows, and a migration for the check on `waiting_for`.

**Add a daily limit per account. Where?**
In the ledger, next to the check of the balance. Its writer takes the payments one after the other, so two payments at once cannot both use the last part of the limit. The rule needs the
limit of the account and currency, and what left it since midnight. Only `pay` and `send` are checked, because every later request moves money that has left already. A payment above the
limit is refused with a reason of its own, which `TransferServiceImpl` turns into a reason code, next to `AM04` and `AB03`. A migration adds that code. Ask first whose midnight counts, and
whether a rejected transfer gives its part of the limit back.

**Why one `Transfer` for both routes, and not two services?**
To the customer it is one thing: send this money to that receiver. Where it goes is our decision, so one request, one
service and one table have it. Only what follows differs, so only that has types of its own, and `apply` cannot be
called on a transfer that no bank sends.

**Why does every transfer need a quote?**
The quote says how much the receiver gets. The rate moves all the time, so the customer must see the exact amounts
before agreeing, and get those amounts. The quote stores the fee, the rate and the received amount, and the transfer
uses only what is stored. It expires after 30 seconds, because we carry the risk that the rate moves in between.

**Why is a quote its own table, and not a first status of the transfer?**
They are two things. A quote is an offer: it never changes, moves no money, and most are never used. A transfer is
money on its way, and its status changes. In one table, every query about transfers would have to leave the quotes out,
and a new rate on the payment date would overwrite the promised one. With two, both rates stay.

**The sender has dollars and the receiver gets euros. Who changes the money?**
We do, from our own account `exchange`. The sender's dollars go into it, and the euros come out of it.
From there they go to the receiver's account, or to the bank that pays them out. The entries of one transfer show what
went in and out, and its sum in each currency shows how much we must buy.

**Where does the exchange rate come from?**
The `exchange-rates` app fetches them every minute and saves them. `ExchangeRateService` finds one: first in Redis, then
in the database. No quote ever waits for the provider. `FileExchangeRateProvider` stands in for a real one, which
replaces that one class.

**What if Redis is down, or has an old or unreadable rate?**
Down: the rate comes from the database, and the log says so. Old: after each save, all copies in Redis are
deleted. When that fails 4 times, a metric counts it, and the old rate is used for at most 60 more seconds. The copy then
expires. Unreadable: the rate comes from the database and replaces the copy, with a warning in the log.

**Why delete the copy, and not write the new rate over it?**
Two writers could end in the wrong order and leave the old rate in Redis. After a delete, the next lookup reads the
newest row. One case is left: a lookup that read the old row before the save can write it to Redis after the delete. That
copy is used for at most 60 seconds from then.

**What if the provider stops answering?**
The last rates count until 10 minutes after the provider published them, and then quotes between two currencies get `503`. The metric
`exchange.rates.age` grows all that time. The app only sends it: the monitoring needs an alarm on it, at 5 minutes, to warn
before quotes stop. `NOTES.md` lists the alarms to set.

**Where is the 1% fee set?**
`transfers.fee-rate` in `core.properties`. An app does not start when it is missing, below 0, or 1
or more. Each quote stores its own fee, so a new share never changes an old transfer.

**Why has `POST /transfers` no idempotency key?**
The id of the quote does that work. `create` locks the quote: the first request inserts the transfer, and each later
one waits, finds it and returns it. `quote_id` is also unique in the table. Two quotes by mistake move no money.

**What are the entries of 100 USD to EUR at 0.92?**
Our account `exchange` stands in the middle.

| Account | USD | EUR |
|---|---|---|
| Sender, `Sent` and `Fee` | -100 and -1 | |
| `fee_income` | +1 | |
| `exchange` | +100 | -92 |
| Receiver, or `bank_clearing_PARTNER` for someone outside | | +92 |

Each ledger transaction adds up to zero in its own currency, and one request saves all of its transactions together. Through a
bank, the dollars and the fee leave with `send`, and the euros follow with `deliver`.

**Which way do you round?**
The fee up and the received amount down, so we never pay out a part of a cent that nobody paid in. The amounts
and the rate are `BigDecimal`, never `double`.

**Why `BigDecimal` for money, and not `double` or whole cents?**
A `double` cannot hold 0.10 exactly, so sums drift. Whole cents in a `long` are exact too, but every caller must know
that 1050 means 10.50, and a `long` that gets too large starts again at a negative number without an error. A
`BigDecimal` is exact, has no largest value, and reads as people write money. The cost is slower sums and one trap:
`equals` sees 10.5 and 10.50 as different. `Currency` gives every amount its decimals, and comparisons use `compareTo`.

**Why is `Currency` an enum of ours, and not text or `java.util.Currency`?**
The number of decimals belongs to the currency: 10.01 USD is 1504 JPY and 3.073 KWD, each rounded down to what that
currency can pay. As text, `USDD` compiles and nothing knows the decimals. `java.util.Currency` knows them, but also
accepts every currency in the world, and we have accounts and rates for five.

**Two transfers in opposite directions. Can they deadlock?**
No. Each locks only its own transfer here, and the ledger takes them one after the other. `SimultaneousRequestsSpec` runs both directions at once.

**Who gets the fee when the bank rejects or returns the money?**
Rejected: the ledger gives back the amount and the fee, so the customer pays nothing. Returned: it gives back the
amount, and the fee stays with us, because we did the work. To give it back too is a business decision, so ask first.
