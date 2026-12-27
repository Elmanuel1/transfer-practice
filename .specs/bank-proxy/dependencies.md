# Dependencies: the bank proxy, and cancelling a transfer

What the design relies on, and where it is documented. Read on 2026-12-27. PostgreSQL, Debezium, Kafka, gRPC and the circuit breaker have more rows in
[the ledger's dependencies](../ledger-service/dependencies.md), which hold here too.

## Payments and cancellations

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 1a | A cancellation is a message with an id of its own, which names the payment | [BNY guide](https://www.bny.com/assets/corporate/documents/pdf/iso-20022/learning-guide-module-7.pdf): `camt.056` has a Cancellation Identification, and the original transaction id | VERIFIED |
| 1b | Its answers are `CNCL`, `PDCR` and `RJCR`, and name the payment too | The same guide, on `camt.029` | VERIFIED |
| 1c | One request covers a payment that was not processed, and one that was. The money of the second comes as `pacs.004` | The same guide: the bank "will initiate a pacs.004 message" | VERIFIED |
| 1d | For instant payments in Europe, "yes" to a recall is `pacs.004`, and "no" is `camt.029` | [EPC122-16](https://www.europeanpaymentscouncil.eu/sites/default/files/kb/file/2025-10/EPC122-16%20SCT%20Inst%20Inter-PSP%20IG%202025%20V1.0.pdf), DS-06 | VERIFIED |
| 1e | An answer can take 15 business days there | [EPC131-17](https://www.europeanpaymentscouncil.eu/sites/default/files/kb/file/2025-04/EPC131-17%20v3.1%20Clarification%20Paper%20SCT%20and%20SCT%20Inst%20scheme%20rulebooks.pdf), pages 13 and 14 | VERIFIED |
| 1f | One recall for each payment | [ECB, TIPS-0087](https://ecb.europa.eu/paym/target/tips/governance/pdf/cr/ecb.tipscr250225_TIPS-0087-SYS.en.pdf), from a search result, not read in full | ACCEPTED RISK. A second one goes out only after `NOOR`, and a bank can refuse it. Signal: such a refusal, or a bank that asks for a second request |
| 1g | A bank pays only once for an id, keeps answering for it, and says "not found" only when that is true | Differs for each bank. Asked before it is connected | ACCEPTED RISK. Signal: two payments for one id |
| 1h | A bank can refuse because it never received the payment: `NOOR`, "NoOriginalTransactionReceived" | EPC122-16, as in 1d, on the reasons of `camt.029` | VERIFIED. A bank with an API of its own needs an answer that means the same. Without one, its "no" counts as any other reason |

## How others let a customer cancel

| # | Practice | Evidence | Status |
|---|---|---|---|
| 2a | Only while the payment was not sent | [Stripe](https://docs.stripe.com/api/payouts/cancel): "if its status is pending". Otherwise an error | VERIFIED |
| 2b | `409` when it is too late | [Wise](https://docs.wise.com/api-reference/legacy/transfer/transfercancel): `409` with a code of its own | VERIFIED |
| 2c | When no answer came, the status decides | [Adyen](https://docs.adyen.com/point-of-sale/basic-tapi-integration/verify-transaction-status), for payments at a terminal: "your integration should automatically check the transaction status" | VERIFIED as practice. The 10 seconds, 3 minutes and 5 minutes are ours, and settings |

**Departure:** after a payment was sent, we also ask the bank, when it takes such requests. The two services above refuse then. ISO 20022 has the message for it.

## Libraries and servers

| # | The design relies on | Evidence | Status |
|---|---|---|---|
| 3a | Several instances can take rows from one table without waiting for each other | [PostgreSQL 17, SELECT](https://www.postgresql.org/docs/17/sql-select.html): `SKIP LOCKED`, for a "queue-like table" | VERIFIED |
| 3b | An HTTP call has no time limit unless it is set | [HttpRequest](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html): without one, it can "block forever". The page does not say whether its limit covers the body. So the proxy sets a limit of its own on the whole exchange, and cancels the call. The limit for connecting is set on the [client](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html) | VERIFIED. The test with a bank that stops in the middle of an answer shows the rest |
| 3c | The client follows no redirect, so a payment goes nowhere else | The same page: the default is `NEVER` | VERIFIED |
| 3d | Each Debezium has a replication slot of its own | [Debezium 3.8](https://debezium.io/documentation/reference/stable/connectors/postgresql.html): "you must assign a unique slot name to each connector" | VERIFIED |
| 3e | A webhook is signed over its raw body and its time, and compared in constant time | [Stripe](https://docs.stripe.com/webhooks): HMAC, with 5 minutes of tolerance | VERIFIED as practice. Each bank has its own way |
| 3f | A webhook can come twice, and out of order | The same page | VERIFIED |
| 3g | Debezium sends the messages that an app writes to the log of PostgreSQL, unless it is told not to | [Debezium 3.8](https://debezium.io/documentation/reference/stable/connectors/postgresql.html): `message.prefix.exclude.list`, with `.*` "to exclude all logical decoding messages" | VERIFIED. A case in `debezium/test.sh` shows it |

## Limits and load, by estimate

At 100 payments a second to one bank, and 2 seconds for each call:

| What | Estimate |
|---|---|
| Calls to the bank that are open at the same moment | 200. The limit for each instance is a setting, 200 by default, on virtual threads |
| Transactions of the proxy | 600 a second: save the payment, the send and the result, and up to 3 times `Find`, which commits too. With 5 ms each, 3 connections are busy. With a standby, each also waits for it. The pool has 10, and the load test shows whether that is enough |
| Status checks while a bank is down for an hour | up to 300,000 open payments, and each is due every 5 minutes. That is 1,000 a second, so the breaker decides: while it is open, no check is made |
| Rows | 8.6 million payments a day at that load. Old rows are not deleted by this plan |
