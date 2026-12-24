# Requirements: the ledger as its own service

Each one follows a pattern of [EARS](https://alistairmavin.com/ears/). Pull requests are those of [plan.md](plan.md).

**Systems:** the transfer service (`transfer-service`), the scheduler, the consumer (`transfer-consumer`), the ledger
(`ledger-service`), the migrations.

**Terms:** a *step* is the ledger work that a transfer waits for. A *first step* is the one that takes the customer's
money: `HOLD`, or `MOVE` for a transfer that was not scheduled. A *round* is one message and its repeats.

| Id | Requirement | Pull request |
|---|---|---|
| L1 | When a quote is sent, the transfer service shall save the transfer with its first step before it calls the ledger. | 9 |
| L2 | When the ledger refuses the first step within 200 ms, the transfer service shall save the transfer as `REJECTED` with `AM04` and answer `422`. | 9, 13 |
| L3 | If the ledger does not answer within 200 ms, then the transfer service shall answer `201`, with `SCHEDULED` for a later payment date and `PENDING` otherwise. | 13 |
| L4 | When a quote that already has a transfer is sent again, the transfer service shall return that transfer as it is now. | 9 |
| L5 | When a bank reports an event, the transfer service shall save the event, its reason and the step in one transaction. | 10 |
| L6 | When a payment date comes, the scheduler shall save the rate and the step in one transaction. | 11 |
| L7 | While a transfer waits for a step, the scheduler shall skip it. | 11 |
| L8 | When a message arrives for a waiting transfer, the consumer shall carry out the step that the row has at that moment. | 7 |
| L9 | If the ledger does not answer the consumer, then the consumer shall try again after 10 seconds, 30 seconds and 5 minutes. | 7 |
| L10 | If the ledger answers no try of a round, and the step has waited for less than 1 hour, then the consumer shall start a new round for it. | 7 |
| L27 | When the consumer starts a new round for a first step, it shall ask the ledger to withdraw that step. | 13 |
| L28 | If the ledger answers no try of a round, and the step has waited for 1 hour or more, then the consumer shall stop, keep the transfer waiting, write an `ERROR` log and count it in a metric. | 7 |
| L29 | When a person sends a stopped step again, the consumer shall carry it out in a new round. | 7 |
| L11 | If the ledger does not answer, then no app shall save a final status for that step. | 9, 13 |
| L12 | The ledger shall save the entries and the balances of a step in one transaction, in which each currency adds up to zero. | 3 |
| L13 | When a step is repeated, the ledger shall give the first answer again and change nothing, also when the balance has changed since. | 3 |
| L14 | If a step is repeated with other amounts, then the ledger shall answer with an error and change nothing. | 3 |
| L15 | If a first step that was never recorded arrives after it was withdrawn, then the ledger shall refuse it. | 4 |
| L16 | When the ledger withdraws a step that it had held, it shall release the whole hold, also the fee. | 4 |
| L17 | If the ledger does not answer, then the transfer service shall answer `503` to account and quote requests. | 13 |
| L18 | The scheduler shall report the age of the oldest waiting step as a metric, so that it is there when the consumer is down. The consumer shall count the rounds without an answer. | 7 |
| L19 | The message to Kafka shall have only the id and the step of the transfer. | 8 |
| L20 | If Kafka, Debezium or the consumer stops, then every waiting step shall be carried out after it runs again, as long as Debezium's slot exists. | 8 |
| L21 | Each app shall use its own database user, which cannot change the schema, drop or delete. | 15 |
| L22 | The migrations shall run as their own process, before the apps. | 15 |
| L23 | If the ledger answers with an error, then the app that called shall keep the transfer waiting, not try the step again, write an `ERROR` log and count it in a metric. | 13 |
| L24 | If a bank reports an event of its own transfer before the first step or `HOLD_PAYOUT` is recorded, then the transfer service shall answer `409` and change nothing. | 10 |
| L25 | If `RETURNED` arrives while `POST` waits, then the transfer service shall save it, and the consumer shall carry out `REVERSE` after `POST`. | 10 |
| L26 | When a withdrawal is repeated, or follows a refusal, the ledger shall give the first answer again and change nothing. | 4 |

## Service levels

Targets to confirm with the first measurements. The project has no traffic yet.

| Signal | Target |
|---|---|
| New transfers that get the ledger's answer in the request | 99.9% |
| Bank events and payment dates carried out within 10 seconds, while the ledger is up | 99.9% |
| New transfers without an answer in the request carried out within 30 seconds, while the ledger is up | 99.9% |
| Oldest waiting step | under 6 minutes after an outage of less than 1 hour ends. Over 15 minutes, a person looks |

The apps only report the metrics. Alarms belong to the deployment.

## Out of scope

See [decisions.md](decisions.md#out-of-scope).
