# Requirements: the ledger as its own service

Each one follows a pattern of [EARS](https://alistairmavin.com/ears/). Pull requests are those of [plan.md](plan.md).

**Systems:** the transfer service (`transfer-service`), the scheduler, the consumer (`transfer-consumer`), the ledger
(`ledger-service`), the reader (`ledger-reader`), the migrations.

**Terms:** a *request* is what a transfer asks the ledger to do, and waits for. A *first request* is the one that takes the customer's money: `SEND`, or `PAY` for a transfer that
was not scheduled. *Manual confirm* is the state of a transfer whose request has waited for 5 minutes.

| Id | Requirement | Pull request |
|---|---|---|
| L1 | When a quote is sent, the transfer service shall save the transfer with its first request before it calls the ledger. | 9 |
| L2 | When the ledger refuses the first request within 200 ms, the transfer service shall save the transfer as `REJECTED` with `AM04` and answer `422`. | 9, 13b |
| L3 | If the ledger does not answer within 200 ms, then the transfer service shall answer `201`, with `SCHEDULED` for a later payment date and `IN_PROGRESS` otherwise. | 13b, 27 |
| L4 | When a quote that already has a transfer is sent again, the transfer service shall return that transfer as it is now. | 9 |
| L5 | When a bank reports an event, the transfer service shall save the event, its reason and the request in one transaction. | 10 |
| L6 | When a payment date comes, the scheduler shall save the rate and the request in one transaction. | 11 |
| L7 | While a transfer waits for a request, the scheduler shall skip it. | 11 |
| L8 | When a message arrives for a waiting transfer, the consumer shall carry out the request that the row has at that moment, unless that is a first request younger than 5 seconds. That one gets the next try. | 7b |
| L9 | If the ledger does not answer the consumer, then the consumer shall try again after 30 seconds and 3 minutes, and then stop. | 7a |
| L10 | When a message arrives for a first request that has waited for more than 15 minutes, the consumer shall skip it. | 14 |
| L27 | While a transfer is in manual confirm, the scheduler shall ask the ledger every 5 minutes what it has for the request, and save that answer. It shall ask the ledger to close a missing request only when that is a first request that has waited for more than 15 minutes. | 14 |
| L28 | If a request has waited longer than its limit, which is 15 minutes to take money and 5 minutes to record a result, and the job had 6 more minutes to settle it, then the scheduler shall report the number of such requests in an `ERROR` log at the start of each run, and in a metric. | 14 |
| L31 | While a request has no final answer, the scheduler shall go on asking, also after its limit. | 14 |
| L29 | If the ledger does not have the request of a transfer in manual confirm, and the request is not closed, then the scheduler shall save the row again, so that the consumer gets a new message. | 14 |
| L30 | While the circuit breaker of the ledger is open, the apps shall treat a request as one without an answer, and shall not call the ledger for it. The job of L27 still calls. | 12b, 14 |
| L11 | If the ledger does not answer, then no app shall save a final status for that request. | 13b |
| L12 | The ledger shall save the entries and the balances of a request in one transaction, in which each currency adds up to zero. | 3 |
| L32 | The ledger shall decide which of our own accounts the money passes through. A request shall name none of them. | 3 |
| L13 | When a request is repeated, the ledger shall give the first answer again and change nothing, also when the balance has changed since. | 3 |
| L14 | If a recorded request is repeated with other amounts, then the ledger shall answer with an error and change nothing. | 3 |
| L15 | If a first request arrives after it was closed, then the ledger shall refuse it. | 4b |
| L16 | When the ledger is asked to close a first request that it does not have, it shall save the refusal in the same transaction as the look, also when the sender has no balance. | 4b |
| L17 | If the ledger does not answer, then the transfer service shall answer `503` to account and quote requests. | 13b |
| L18 | The scheduler shall report the age of the oldest waiting request as a metric, so that it is there when the consumer is down. The consumer shall count the messages whose last try got no answer. | 7b |
| L19 | The message to Kafka shall have only the id and the request of the transfer. | 8a, 8b |
| L20 | If Kafka, Debezium or the consumer stops, then every waiting request shall be carried out after it runs again, as long as Debezium's slot exists and the request is not in manual confirm. | 8b |
| L21 | Each app shall use its own database user, which cannot change the schema, drop or delete. | 16 |
| L22 | The migrations of each database shall run in a container of their own, which is deployed separately from the apps. | built |
| L23 | If the ledger answers with an error, then the app that called shall keep the transfer waiting, not repeat that message, write an `ERROR` log and count it in a metric. | 13b |
| L24 | If a bank reports an event of its own `PENDING` transfer before the first request is recorded, then the transfer service shall answer `409` and change nothing. | 10 |
| L25 | If `RETURNED` arrives while `DELIVER` waits, then the transfer service shall save it, and the consumer shall carry out `RETURN` after `DELIVER`. | 10, 13b |
| L26 | When the ledger is asked again about a request that it recorded, refused or closed, it shall give the first answer again and change nothing. | 4b |
| L53 | The ledger shall save each movement of money as one transaction in one currency, with a debit and a credit of the same amount, and never change it. | 25 |
| L54 | When a customer sends money to someone outside, the ledger shall use the account that it has for the same name, bank and account number, or open one. | 25 |
| L55 | The ledger shall let the money in transit of a payment leave once: to the receiver, or back to the sender. | 25 |
| L56 | If `deliver` names another currency for the receiver or another bank than `send` did, or a repeat of `send` does, then the ledger shall answer with an error and change nothing. | 25 |
| L33 | The ledger shall answer a request only after the transaction that saves it is committed. | 18 |
| L34 | If a balance is not what the ledger read or cached, then the ledger shall save nothing of that batch. | 18 |
| L35 | If two instances of the ledger handle the same transfer at the same moment, then the ledger shall give and save one answer. | 18, 19 |
| L36 | While an instance of the ledger does not have the lock, it shall fail each request with `UNAVAILABLE` and save nothing. | 19 |
| L37 | If 10,000 requests wait, then the ledger shall fail a new one with `UNAVAILABLE`. | 19 |
| L38 | If the writer loses its connection, then it shall fail the requests that wait, and ask for the lock again. | 19 |
| L39 | The ledger shall cache a balance only after a commit, and clear the cache when a save fails or the lock is lost. | 20 |
| L40 | If a batch cannot be saved, then the ledger shall save its requests one at a time. | 21 |
| L41 | If a save ends with an error of Java, then the app shall fail its calls and free the lock. | 19 |
| L42 | If a caller stopped waiting before the save of its request starts, then the ledger shall drop the request. | 21 |
| L43 | The ledger shall report its calls, answers, queue, batches, saves, and whether it is the writer, as the metrics in [logs and metrics](decisions.md#logs-and-metrics). | 24a, 24b |
| L48 | The ledger shall write one log line for each answer that it gives, with the id of the transfer, and only one for a `Confirm` call that is too large. An error shall be logged with its message, its causes and its stack trace. No log line of any app shall have a name, an address or an account number at a bank. | 24c, 26 |
| L49 | No metric shall have a tag with an id of a transfer, an account or a customer. | 24b |
| L50 | When a waiting request gets its final answer from the consumer or the job, that app shall report how long the request waited, as a metric. | 7b, 14 |
| L45 | If working out one request of `Record` ends with an `Error`, then the ledger shall answer that request with an error, and save nothing of it. If it has recorded or refused the request before, then it shall fail the call with `UNAVAILABLE`. | 21 |
| L46 | When the ledger is asked about a request that it has not saved, it shall answer without working the request out. | 4b |
| L57 | If one request of a `Confirm` call gets no answer, then the ledger shall still give the answers of the others, unless an error of Java stops the writer. | 4b |
| L58 | When an app asks for the balances of an account, the reader shall give for each currency the available balance and, when the app asks for it, the posted one: the available balance plus the money and the fee of each payment that is sent and neither delivered nor given back. | 22b, 13b |
| L59 | When the ledger confirms that it took the money for a payment that a bank has to send today, the apps shall save the transfer as `IN_PROGRESS`. Until then a transfer without a later payment date shall be `PENDING`. When the payment date of a scheduled transfer that a bank pays comes, the scheduler shall save it as `IN_PROGRESS`. | 27 |
| L60 | While a transfer is `PENDING`, the API shall show it as `IN_PROGRESS`. | 27 |
| L61 | If the ledger confirms only after 15 minutes that it took the money for a payment that a bank has to send today, then the scheduler shall let the transfer wait for `RETURN` with the reason `AB03`, and the transfer shall be `REJECTED` once the money and the fee are back. A payment of today to one of our accounts shall become `COMPLETED`, however late the ledger confirms it. | 27 |
| L47 | If the machine of the writer is gone without closing its connections, then the client of the ledger shall stop calling it within 15 seconds. | 12a |
| L44 | The reader shall answer from the database, with a user that can only read. | 16, 22b |
| L51 | When the ledger answers with something that was saved before, and the database has a standby that commits wait for, the ledger shall answer only after that standby has it. | 19 |
| L52 | If the reader has used all its connections, then the writer shall still be able to connect. | 16 |

## For the bank connection

See [the requirements of the bank proxy](../bank-proxy/requirements.md).

## Service levels

Targets to confirm with the first measurements. The project has no traffic yet.

| Signal | Target |
|---|---|
| New transfers that get the ledger's answer in the request | 99.9% |
| Bank events and payment dates carried out within 10 seconds, while the ledger is up | 99.9% |
| New transfers without an answer in the request carried out within 1 minute, while the ledger is up | 99.9% |
| Oldest waiting request | under 10 minutes after an outage of up to 5 minutes ends. A longer outage takes about as long again to settle at 100 transfers a second. Past its limit, a person looks |

The apps only report the metrics. Alarms belong to the deployment. [The dashboard](decisions.md#the-dashboard) says which metric shows each target.

## Out of scope

See [decisions.md](decisions.md#out-of-scope).
