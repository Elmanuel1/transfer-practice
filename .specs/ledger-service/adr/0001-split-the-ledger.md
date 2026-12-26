# ADR 0001: Split the ledger into its own service

- **Status:** Proposed
- **Date:** 2026-12-23
- **Deciders:** the owner of the repository
- **Scope:** `transfer-service`, `scheduler`, the new `transfer-consumer` and `ledger-service`

## Context

- A balance is the most sensitive data here. Every app that shares the database can change it.
- `transfer-service` is meant to face customers. The part that changes balances should not be reachable from outside.
- Today one database transaction saves the transfer and moves the money. Two services cannot share one, so each request can
  succeed on one side and be unknown on the other.
- A customer must still hear "not enough money" in the same request.

## Decision

- **The ledger owns entries and balances**, in its own database and one transaction.
- **The ledger does the bookkeeping.** The transfer service says what happens to a payment. The ledger decides which of our own
  accounts it passes through.
- **The transfer is saved first, then the ledger is called** over gRPC, once, with a deadline of 200 ms.
- **A missing answer is repeated** through Debezium, Kafka and `transfer-consumer`: 3 tries within 5 minutes.
- **The ledger gives one answer per request, forever**, also a refusal. So a repeat is always safe.
- **After 5 minutes the transfer is in manual confirm.** A job asks the ledger every 5 minutes what it has. A request that the ledger does not
  have is tried again. A first request is closed there after 15 minutes, and a late call is then refused.
- **A payment has a result, or a person has it, within about 1 hour.** Each request has its part of that hour.

## Industry practice

| Pattern | Source | Here |
|---|---|---|
| The ledger is the system of record, and entries never change | [Stripe](https://stripe.dev/blog/ledger-stripe-system-for-tracking-and-validating-money-movement) | Followed. The balance is stored too, so a check reads one row |
| Hold first, then post or void | [TigerBeetle](https://docs.tigerbeetle.com/coding/two-phase-transfers/) | Departs. The money moves into our account for money in transit, and then on or back. So there are only debits and credits, and a statement shows the payment at once. We also remember that a payment which never arrived was closed |
| Save the id before sending. A failed id stays failed | [TigerBeetle](https://docs.tigerbeetle.com/coding/reliable-transaction-submission/) | Followed |
| Same request, same answer. Other content is an error | [AWS](https://aws.amazon.com/builders-library/making-retries-safe-with-idempotent-APIs/) | Followed |
| Retry in one place only | [AWS](https://aws.amazon.com/builders-library/timeouts-retries-and-backoff-with-jitter/) | Followed |
| Saga: a chain of local transactions, with one that undoes what was done when a later one fails | [microservices.io](https://microservices.io/patterns/data/saga.html) | Followed. The transfer side runs it |
| Outbox table for messages | [Debezium](https://debezium.io/blog/2019/02/19/reliable-microservices-data-exchange-with-the-outbox-pattern/) | Departs. The `transfers` row is the message, so the fact is written once. An outbox protects other teams from our columns, and here the only reader is ours |

## Consequences

- Only one small app can change a balance, and it can be closed off from the internet.
- The ledger has the names and account numbers of the people who are paid outside, so that a statement needs no other service. They stand in one table, where they can be cleared.
- The two sides can disagree for a moment. The transfer row shows it, and a metric reports the oldest one.
- A refused transfer uses up its quote. A new try needs a new quote.
- A new kind of payment changes the ledger too, because it must know how to record it.
- There is more to run: three apps, a database, Debezium and Kafka. [ADR 0002](0002-one-writer.md) says why the ledger has two of them.
- Debezium must be restarted when it exits, and its slot must be watched. See rows 1g, 1h and 1k of
  [dependencies.md](../dependencies.md).

## Alternatives considered

- **Keep one database:** simplest, and right for one team and one app. It does not close off the balances.
- **Split balances from entries:** a balance could then differ from its entries. No system we read does this.
- **Ledger transactions made by the transfer service:** a ledger that knows nothing of payments. But both services must then
  agree on the ids of our own accounts, and a wrong list of entries can move the wrong money.
- **A transaction over both databases:** both must be up for every transfer, and a crash leaves locks behind.
- **Only Kafka, without a direct call:** the customer would not hear "not enough money" in the request.
- **An outbox table:** writes the same fact twice, for one reader that is ours.
- **The scheduler repeats the calls:** fewer parts, but a second path next to the log, and each repeat waits for a run.
- **SBE instead of Protobuf:** faster to read, but the network and the database take most of the time.
