# ADR 0001: One proxy app for each bank, on a shared library

- **Status:** Proposed
- **Date:** 2026-12-27
- **Deciders:** the owner of the repository
- **Scope:** `bank-proxy`, the apps of the banks, `transfer-consumer`, `scheduler`

## Context

- The ledger takes the money for a payment to another bank, and nothing gives that payment to the bank.
- Banks differ in their messages, codes and signatures. The rules that keep money safe are the same for all.
- A call to a bank can end without an answer, and the payment can still be made.

## Decision

- A library holds the tables, the rules and the calls. The app of a bank adds a translator and settings.
- Each app has its own database and keys.
- The transfer side calls the proxy over gRPC. Results come back through Debezium and Kafka as an id, and by asking.
- The proxy saves before it calls, asks before it sends again, and gives money back only on proof.
- A customer can cancel. Before a send, the proxy stops the payment, and the bank confirms that it does not have it. After it, the bank does, or the proxy when the bank never had the payment.

## Considered

| Option | Why not |
|---|---|
| Call the bank from `transfer-consumer` | Slow banks would hold up the messages of all others, and the keys of every bank would be in one app |
| One proxy app for all banks | One bank that is down or slow takes connections and workers from the others |
| Call the bank in the request of the customer | The customer waits for the bank, and a crash needs the way through Kafka anyway |
| The proxy waits for the bank before it replies | At 100 payments a second, 200 calls would be open in the consumer |
| Retry topics in Kafka between the proxy and the bank | Each step needs the row and its lock. A time on the row does the same with fewer parts |
| Cancel without a table | A cancellation request has an id, an answer and repeats of its own |

## Consequences

- One more app, database and Debezium process for each bank.
- A payment to a bank passes through Kafka twice, which adds less than a second.
- A bank that never answers leaves the money in transit until a person acts. The tool for that is not part of this decision.
- **Better than today:** results are signed, and a lost message is found within 5 minutes.
