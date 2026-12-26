# Walk-through

A guide to the code: what to read first, then questions about the design with their answers.

## Reading order

Paths are under `src/main/java/com/example/transfers/` of the module `core` unless they say otherwise. `apis/` and
`exception/ApiExceptionHandler.java` are in `transfer-service`, `DueTransferJob` is in `scheduler`, `WaitingTransferHandler` in `transfer-consumer`,
and `ExchangeRateJob` is in `exchange-rates`. `Currency`, `AccountBalance`, `LedgerTransaction` and `LedgerEntry` are in
`ledger-model`. `Database` and `DbTransaction` are in `database`.

1. `flyway/transfers/V1` to `V21`: the nine tables, the constraints that hold when code is wrong, and the
   publication that says which transfers wait.
2. `models/quote/TransferOrder.java`: what the customer asked for; two equal orders are the same request.
   `Counterparty.java` is one of our accounts or someone outside, which decides the route. `Price.java` and
   `Quote.java`: what it costs, and until when.
3. `models/ledger/LedgerTransaction.java`, `LedgerEntry.java`: one movement of money, which must add up to zero. The
   kinds are `HOLD`, `POST`, `CANCEL` and `REVERSE` through a bank, `MOVE` inside.
4. `models/account/Account.java`, `models/accountbalance/AccountBalance.java`: an account has one balance per currency. `afterAll` has the rules: it
   says what each kind does to posted and held.
5. `models/transfer/Transfer.java`: what all transfers share. `start` turns a quote into one, and picks the route.
   `CompletedTransfer.java` and `BankTransfer.java`: where it leads. One record per state, with only its legal moves.
6. `models/transfer/TransferOutcome.java`: the result of a step: the transfer and its ledger
   transactions.
7. `database/Database.java`, `DbTransaction.java`: the transaction block, and the proof that one is open.
8. `services/ledger/LedgerServiceImpl.java`: record: refuse when a balance would be overdrawn, else save each locked balance, insert the
   transactions and their entries in one batch per table.
9. `services/quote/QuoteServiceImpl.java`: check the key, price the order, insert the quote. The settings are in
   `models/quote/TransferRules.java`, and the rate comes from
   `services/exchangerate/`.
10. `services/transfer/TransferServiceImpl.java`: create from a quote, send a scheduled one, and carry out what a transfer waits for.
    `services/bankevent/BankEventServiceImpl.java`: what a bank reports, saved once, with what it asks the ledger.
11. `models/ledger/TransferMovement.java`: the ledger entries of every step.
12. `repositories/`: one interface per entity, with its SQL in the `Impl`; a ledger transaction is saved with its
    entries. `ForUpdate` in a name means that it locks a row. A unique constraint accepts an idempotency
    key once, and the id of a bank event.
13. `apis/`: controllers, and the request types that check the input.
14. `exception/ApiExceptionHandler.java`: which failure becomes which HTTP status.
15. `src/test/groovy/.../TransferMovementSpec.groovy`, `BankTransferSpec.groovy`, `LedgerSpec.groovy`, the `cleanup()`
    in `ApiSpecification.groovy`, then `SimultaneousRequestsSpec.groovy`: the proof.

## Questions

**Why this structure and not one class per endpoint with SQL inside?**
The money rules run with plain values, no database. `BankTransferSpec` checks 19 event histories that way. The service
holds only the order of the steps and the transaction.

**How does the service know where to send the money?**
The counterparty is one of our accounts, with an `accountId`, or someone outside, with a name, an account number and a
bank. To an account of ours the money moves inside. To someone outside the bank of the sending account sends it. The
caller says who receives it, never how.

**What if an account id of ours does not exist?**
It is `404`, and no money moves. It is never sent to a bank as a name.

**Is a payment for today instant?**
To one of our accounts, yes: it moves when the transfer is created. To someone outside we hold the money and it is
`PENDING` at once, but it arrives when the banks are done. We learn that from the bank's `SETTLED`.

**What happens with a payment date next week?**
The money is held and the transfer is `SCHEDULED`. A job looks every minute for transfers whose date has
come, locks each one, and decides what happens if it is still `SCHEDULED` and waits for nothing. When the rate fell too far, it waits with `Return` on both routes. Otherwise a bank gets it then,
and inside it waits with `DeliverInside`. `transfer-consumer` moves the money of those that wait. Two copies of the scheduler can run the job at the same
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

**Does the limit count for a payment of today?**
No. The customer uses the quote within its 30 seconds and gets exactly its price, as at Airwallex and Thunes. The limit
is for the days between the quote and a later payment date. A quote for tomorrow that is used just after midnight is
still valid, so it also keeps its price.

**Why does such a transfer hold only one currency?**
The dollars to send are known, the euros to pay out are not. The dollars are held at once. The euros are held on the
day, once the rate is known, so no ledger entry ever has to change.

**Why hold the money before the payment date?**
The customer agreed to a payment, and we make it. Without the hold the money could be gone on the day. The cost is that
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
The rules for saving an entity then live in one place. `AccountBalanceService.save` only writes the balance row.
`LedgerService.record` is its only caller, and it saves the balance and the entries that explain it in one transaction.
The compiler does not stop another service from calling `save`, but the check after every API test finds a balance that
its entries do not explain.

**Why does every service and repository have an interface?**
A caller then depends on what a class does, not on how. The `Impl` classes are package-private, so nothing outside
their package can name one. For repositories this keeps SQL away from the rules. For services it is a consistent
boundary; with one implementation each, the cost is one more small file per service.

**How do you know a service uses only its own repository?**
Architecture tests fail the build when a service class uses more or less than one repository, or one that belongs to
another entity. Another entity is reached through its service.

**A controller has the whole service. Can it change a balance?**
Not by accident. `LedgerService.record` needs a `DbTransaction`, and an architecture test stops controllers from using
the `database` package, the only place to get one.

**Why do all entries add up to zero, and how is that tested?**
Money that leaves one account arrives in another, so each movement has a minus on one side and the same plus on the
other. A sum that is not zero means money appeared or vanished. It is held in three places:

- The `LedgerTransaction` constructor refuses entries that do not add up to zero in one currency.
- `LedgerSpec` checks the sum of all entries after each step of a transfer: hold, settle, reject, return, early return.
- `cleanup()` runs after every API test, also those with 20 requests at once. It checks that all entries add up to
  zero, that each transaction has at least two entries in one currency that add up to zero, and that each stored
  balance equals its entries. As each transaction is zero in one currency, the ledger is zero in each currency too.

**The sum is zero. Can the ledger still be wrong?**
Yes. Entries on the wrong customer, or for the wrong amount, still add up to zero. The third check finds a stored
balance that its entries do not explain, and `BankTransferSpec` checks the exact amounts.

**A settled transfer of 300 with a fee of 3 has two entries of -303 on the customer. Did we take 606?**
No. The `HOLD` reserves the money and the `POST` takes it. Posted leaves out `HOLD` and `CANCEL` entries, and held
counts only holds that nothing resolves. The kind decides what an entry means for a balance.

**Why is the clearing balance not stored?**
Every transfer through one bank in one currency uses the same clearing account. A stored balance would need its lock, so all
customers would wait for each other. Add up its `POST` and `REVERSE` entries when the balance is needed.

**Why store the balances when the ledger already explains them?**
Each transfer checks the available balance. Reading one row costs the same with ten entries or ten million. The second
copy is safe because one transaction, holding the lock on the balance, writes both.

**Why is a balance a row of its own, and not a column of the account?**
An account can hold dollars and euros. With one row per currency, the money of one is never spent as the other, a new
currency is a new row, and a payment in dollars does not wait for one in euros.

**One account sends and receives in the same transfer. What happens?**
It is an exchange: 100.00 dollars leave its dollar balance and 92.00 euros arrive in its euro balance, through our
exchange accounts. It is the same request and code as for two accounts. In one currency it is `422`: nothing would
move.

**One balance gets thousands of payments. Does this scale?**
Different balances never wait for each other, so more customers are no problem. Payments from one balance wait in line,
because each needs to know what the one before it left. When one becomes too busy, first let money that comes in skip
the lock and add it up later. Then split the balance over several rows, each with part of the money. The price is that
a payment may need to look in more than one row.

**Two requests each ask for the last 300. What happens?**
A quote reserves nothing, so both get one. For the transfer, both run `SELECT ... FOR UPDATE` on the balance. The
first gets the row, the second waits. When the first commits, the second reads the new balance and gets `422`. Its transfer is `REJECTED`.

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
At each `database.inTransaction` block: two for `create` on `TransferService`, one for `sendScheduled` there, one for `carryOut`, which is the second one of `create`, and one for
`receive` on `BankEventService`. An exception inside the block rolls everything back.

**Why has saving a quote no transaction?**
It is one insert, and one statement is already saved whole or not at all. A block is for several writes that belong
together, or for a lock. A quote has neither.

**What stops someone from locking or writing outside a transaction?**
The compiler. Every such method takes a `DbTransaction`, and only `Database` can create one, inside a block. An
architecture test makes sure that a new repository method that locks or writes takes one too. Java cannot stop code
from keeping the object after its block ends, as Rust would, so it must not be stored in a field.

**Why is each transfer state its own type?**
An illegal move then does not compile: `Rejected` has no `settle` method. Each method also names where it leads, such
as `TransferOutcome<Returned> giveBack()` on `Settled`. The state and the event come from a row and a request, so `apply`
still decides at run time. The `switch` in `BankTransfer.apply` has no `default`, so a new state or event
does not compile until every case is written.

**What is a `WaitingTransfer`?**
A transfer that asked the ledger service to move its money and has no answer yet. Its records are
`Pay`, `Send`, `DeliverInside`, `Deliver` and `Return`. `recorded` says what the transfer becomes when the ledger did it. Only `Pay` and `Send`
have `refused`, because every later request moves money that we have already. A bank event for a waiting transfer is
refused, except a return while `Deliver` waits: it is kept, and follows.

**A bank reports `SETTLED`. When does the money move?**
`receive` saves the event, and the transfer waits with `Deliver`. The bank gets its `200` then. `transfer-consumer` gets a message, records the
money and makes the transfer `SETTLED`, in one transaction. The bank does not wait for the ledger, and its event is never lost: it is
saved together with what is still to do.

**Why is a new transfer saved before its money moves?**
The ledger is going to be a service of its own, and no transaction covers both. So `create` first saves the transfer as
waiting, and then moves the money in a second transaction. When the app stops in between, the row says what is still to do, and
`transfer-consumer` does it. The customer gets an error then, and finds the transfer by sending the same quote again.

**A customer has too little money. Why is that transfer saved?**
The decision has to stay the same however often the quote is sent. The transfer is `REJECTED` with `AM04`, the first request gets
`422`, and the same quote returns that transfer from then on. A new try needs a new quote.

**Can code still build a wrong state by hand?**
Yes. Record constructors are public here, so `new BankTransfer.Settled(...)` compiles anywhere. Only the moves in
`BankTransfer` and `TransferRow.toTransfer`, which reads a stored row, are meant to use them.

**What is checked before a bank event changes anything?**
In `BankEventService.receive`, in this order: the transfer exists (`404`), this bank sends it (`404`), the event id is
new or repeats the same event (`409` otherwise), and the state allows the change (`409`). Each of these `409` is logged as an
error, because the bank and we then disagree about real money. An event that comes before the money of a payment of today is held is `409` too, with a warning:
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
The transfer becomes `ReturnedEarly`, stored as `PENDING` with `return_received`. The hold stays. After `SETTLED`
the transfer waits with `Deliver`, which records a `POST`, and then with `Return`, which records a `REVERSE`. In between it is `SETTLED`.
So the ledger shows the money going out and coming back.

**Why is `REJECTED` refused after an early `RETURNED`?**
Only settled money can come back, so the return proves the bank settled the transfer.

**Can two transactions deadlock?**
No. A new transfer is saved in a transaction that locks only its quote. Whatever moves money locks the transfer with its quote first, and
then the balances in order of account and then currency. A bank event locks only its transfer with the quote, and then inserts one event id. When
another event has the same id at that moment, it waits for that one, which needs no more locks. A quote only inserts its own row. Nothing locks our own accounts,
such as clearing.

**What does it cost?**
A quote is four statements: look up the key, read the account and its currencies, insert the quote. Between our accounts
it also reads the receiver, which is two more. A transfer through a bank is nine. Three save it: lock the quote, look for an earlier
transfer, insert the transfer. Six hold the money: lock the transfer, lock the balance, update the balance, insert the ledger
transactions, insert their entries, update the transfer. Inside, the second balance adds a lock and an update. An event is four: lock the transfer, look for
the id, insert the event, update the transfer. Its money is seven more: `transfer-consumer` reads the transfer, and then does the same six. Two currencies add rows to a batch, not statements. None of these grows with the data. Reading the ledger is O(entries of
the account), holds included. Transfers from one balance run one at a time; other balances are not affected.

**Why two inserts for the ledger and not one?**
The rows go into two tables, and an entry points at its ledger transaction, so the transactions go in first. The order
inside the batch matters too: a `REVERSE` points at its `POST`.

**What input breaks it?**
A very long ledger, because it is returned whole. A forged event, because nothing checks who sent it. A lock held
longer than 10 seconds gives a `500`.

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
method on the states it is legal from, and a new state if it needs one. If it releases the hold and the
transfer may end as `REJECTED`, it returns a `WaitingTransfer.Return`, and the services, tables and controller stay as they are. If it moves money in a
new way, it needs a `WaitingTransfer` whose `recorded` has the new movement, a `LedgerRequest` with its case in `TransferRow.toTransfer`, a new
`LedgerTransactionKind`, a case in `AccountBalance.afterAll`, and a migration for the checks on `waiting_for` and `kind`.

**Add a daily limit per account. Where?**
The rule is a new method on `AccountBalance`, given the day's total and the new amount, with the limit as a column on
`balances`, so it is one limit per currency. The total comes from `LedgerService`: the `HOLD` and `MOVE` entries of that
account and currency since midnight. `TransferServiceImpl.askLedger` calls both once the balance is locked, which makes the
check safe, also when `transfer-consumer` carries the transfer out. Only a `FirstRequest` is checked, because every later request moves money that we have already. A transfer above the
limit becomes `REJECTED`, with a reason code of its own. A migration adds that code next to `AM04` and `AB03`, the codes that a transfer inside can have. Ask first whose midnight counts, and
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
We do, from our own accounts. The sender's dollars go into `exchange_USD`, and the euros come out of `exchange_EUR`.
From there they go to the receiver's account, or to the bank that pays them out. The entries of one transfer show what
went in and out, and the balances of the exchange accounts show how much of each currency we must buy.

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
The bank stands in the middle, with one exchange account per currency.

| Account | USD | EUR |
|---|---|---|
| Sender | -101 | |
| `fee_income_USD` | +1 | |
| `exchange_USD` | +100 | |
| `exchange_EUR` | | -92 |
| Receiver, or `bank_clearing_PARTNER_EUR` for someone outside | | +92 |

It is two ledger transactions, one per currency, saved together. Each adds up to zero in its own currency. Through a
bank, the same entries are first a `HOLD` and then a `POST`.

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
No. `AccountBalanceService.findAllForUpdate` always locks in the same order: the lower account id first, and in one
account the currencies in the order of the enum. `SimultaneousRequestsSpec` runs both directions at once.

**Who gets the fee when the bank rejects or returns the money?**
Rejected: the `CANCEL` releases the whole hold, so the customer pays nothing. Returned: the `REVERSE` gives back the
amount, and the fee stays with us, because we did the work. To give it back too, `giveBack` in `TransferMovement` would
use all entries of the `POST`. That is one line, but a business decision, so ask first.
