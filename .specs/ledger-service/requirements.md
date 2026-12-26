# Requirements: the ledger as its own service

Each one follows a pattern of [EARS](https://alistairmavin.com/ears/). Pull requests are those of [plan.md](plan.md).

**Systems:** the transfer service (`transfer-service`), the scheduler, the consumer (`transfer-consumer`), the ledger
(`ledger-service`), the reader (`ledger-reader`), the migrations.

**Terms:** a *step* is the call that a transfer waits for. In this plan it always goes to the ledger. What the ledger
gets is a *request*. A *first step* is the one that takes the customer's money: `SEND`, or `PAY` for a transfer that
was not scheduled. *Manual confirm* is the state of a transfer whose step has waited for 5 minutes.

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
| L9 | If the ledger does not answer the consumer, then the consumer shall try again after 30 seconds and 3 minutes, and then stop. | 7 |
| L10 | When a message arrives for a first step that has waited for more than 15 minutes, the consumer shall skip it. | 14 |
| L27 | While a transfer is in manual confirm, the scheduler shall ask the ledger every 5 minutes what it has for the step, and save that answer. It shall ask the ledger to close a missing step only when that is a first step that has waited for more than 15 minutes. | 14 |
| L28 | If a step has waited longer than its limit, which is 15 minutes to take money and 5 minutes to record a result, and the job had 6 more minutes to settle it, then the scheduler shall report the number of such steps in an `ERROR` log at the start of each run, and in a metric. | 14 |
| L31 | While a step has no final answer, the scheduler shall go on asking, also after its limit. | 14 |
| L29 | If the ledger does not have the step of a transfer in manual confirm, and the step is not closed, then the scheduler shall save the row again, so that the consumer gets a new message. | 14 |
| L30 | While the circuit breaker of the ledger is open, the apps shall treat a step as one without an answer, and shall not call the ledger for it. The job of L27 still calls. | 12, 14 |
| L11 | If the ledger does not answer, then no app shall save a final status for that step. | 9, 13 |
| L12 | The ledger shall save the entries and the balances of a request in one transaction, in which each currency adds up to zero. | 3 |
| L32 | The ledger shall decide which of our own accounts the money passes through. A request shall name none of them. | 3 |
| L13 | When a request is repeated, the ledger shall give the first answer again and change nothing, also when the balance has changed since. | 3 |
| L14 | If a recorded request is repeated with other amounts, then the ledger shall answer with an error and change nothing. | 3 |
| L15 | If a first request arrives after it was closed, then the ledger shall refuse it. | 4 |
| L16 | When the ledger is asked to close a first request that it does not have, and the sender has a balance, it shall save the refusal in the same transaction as the look. Without a balance it shall answer with an error and save nothing. | 4 |
| L17 | If the ledger does not answer, then the transfer service shall answer `503` to account and quote requests. | 13 |
| L18 | The scheduler shall report the age of the oldest waiting step as a metric, so that it is there when the consumer is down. The consumer shall count the messages whose last try got no answer. | 7 |
| L19 | The message to Kafka shall have only the id and the step of the transfer. | 8 |
| L20 | If Kafka, Debezium or the consumer stops, then every waiting step shall be carried out after it runs again, as long as Debezium's slot exists and the step is not in manual confirm. | 8 |
| L21 | Each app shall use its own database user, which cannot change the schema, drop or delete. | 16 |
| L22 | The migrations of each database shall run in a container of their own, which is deployed separately from the apps. | 16 |
| L23 | If the ledger answers with an error, then the app that called shall keep the transfer waiting, not repeat that message, write an `ERROR` log and count it in a metric. | 13 |
| L24 | If a bank reports an event of its own transfer before the first step is recorded, then the transfer service shall answer `409` and change nothing. | 10 |
| L25 | If `RETURNED` arrives while `DELIVER` waits, then the transfer service shall save it, and the consumer shall carry out `RETURN` after `DELIVER`. | 10 |
| L26 | When the ledger is asked again about a request that it recorded, refused or closed, it shall give the first answer again and change nothing. | 4 |
| L53 | The ledger shall save each movement of money as one transaction in one currency, with a debit and a credit of the same amount, and never change it. | 25 |
| L54 | When a customer sends money to someone outside, the ledger shall use the account that it has for the same name, bank and account number, or open one. | 25 |
| L55 | The ledger shall let the money in transit of a payment leave once: to the receiver, or back to the sender. | 25 |
| L56 | If `deliver` names another currency for the receiver or another bank than `send` did, or a repeat of `send` does, then the ledger shall answer with an error and change nothing. | 25 |
| L33 | The ledger shall answer a request only after the transaction that saves it is committed. | 18 |
| L34 | If a balance is not what the ledger read or cached, then the ledger shall save nothing of that group. | 18 |
| L35 | If two instances of the ledger handle the same transfer at the same moment, then the ledger shall give and save one answer. | 18, 19 |
| L36 | While an instance of the ledger does not have the lock, it shall fail each request with `UNAVAILABLE` and save nothing. | 19 |
| L37 | If 10,000 requests wait, then the ledger shall fail a new one with `UNAVAILABLE`. | 19 |
| L38 | If the writer loses its connection, then it shall fail the requests that wait, and ask for the lock again. | 19 |
| L39 | The ledger shall cache a balance only after a commit, and clear the cache when a save fails or the lock is lost. | 20 |
| L40 | If a group cannot be saved, then the ledger shall save its requests one at a time. | 21 |
| L41 | If a save ends with an error of Java, then the app shall fail its calls and free the lock. | 19 |
| L42 | If a caller stopped waiting before the save of its request starts, then the ledger shall drop the request. | 21 |
| L43 | The ledger shall report its calls, answers, queue, groups, saves, and whether it is the writer, as the metrics in [logs and metrics](decisions.md#logs-and-metrics). | 24 |
| L48 | The ledger shall write one log line for each answer that it gives, with the id of the transfer. An error shall be logged with its message, its causes and its stack trace. No log line of any app shall have a name, an address or an account number at a bank. | 24 |
| L49 | No metric shall have a tag with an id of a transfer, an account or a customer. | 24 |
| L50 | When a waiting step gets its final answer from the consumer or the job, that app shall report how long the step waited, as a metric. | 7 |
| L45 | If working out one request ends with an `Error`, then the ledger shall answer that request with an error, and save nothing of it. If it has recorded or refused the request before, then it shall fail the call with `UNAVAILABLE`. | 21 |
| L46 | When the ledger is asked about a request that it has not saved, it shall answer without working the request out. | 4 |
| L47 | If the machine of the writer is gone without closing its connections, then the client of the ledger shall stop calling it within 15 seconds. | 12 |
| L44 | The reader shall answer from the database, with a user that can only read. | 16, 22 |
| L51 | When the ledger answers with something that was saved before, and the database has a standby that commits wait for, the ledger shall answer only after that standby has it. | 19 |
| L52 | If the reader has used all its connections, then the writer shall still be able to connect. | 16 |

## For the bank connection

Not built by this plan. The reasons are in [decisions.md](decisions.md#sending-to-a-bank).

| Id | Requirement |
|---|---|
| B1 | While the money of a transfer is not in transit, the consumer shall not give it to the proxy. |
| B2 | When the proxy tries a payment, it shall save "sending" and the time before it calls the bank, under the lock of the row, and only while the payment has no final result and no cancellation request. |
| B3 | While one instance of the proxy has the claim on a payment, another instance shall not call the bank for it. |
| B4 | The proxy shall send a payment at most 3 times, always with the same id. |
| B5 | The proxy shall send a payment again only when the bank says that it does not have it, and the time in which that is not trusted has passed since the last send. |
| B24 | The time in which "not found" is not trusted shall be a setting of each bank, with a default of 3 minutes. After each send the proxy shall wait that long before it checks. Within it, the proxy shall treat "not found" as in progress. |
| B6 | If the bank does not have the payment after the last send, then the proxy shall send it a cancellation request, and report "not paid" only once the bank answers `CNCL`. Any other answer, or none, is handled as in B7. |
| B25 | If the setting of a bank says that it does not cancel a payment that it does not know, then the proxy shall send nothing more, go on polling, and call a person. |
| B26 | When the transfer service asks to cancel a payment that was not sent yet, the proxy shall save the cancellation, answer `CNCL`, and refuse a payment with that id from then on. |
| B27 | If the transfer service asks to cancel a payment that was sent already, then the proxy shall answer `RJCR`, and change nothing. |
| B7 | If the bank gives no final answer, then the proxy shall ask for the status every 5 minutes until there is one, and shall call a person 30 minutes after the first send. |
| B8 | If a payment has no result 12 hours after sending, then the proxy shall call a person again. |
| B9 | When the bank answers after a person was called, the proxy shall accept the answer. |
| B10 | While the transfer waits for the result of the proxy, the scheduler shall ask the proxy for it every 5 minutes. |
| B11 | If a result arrives while the transfer still waits for `SEND_TO_BANK`, then the consumer shall accept it. |
| B12 | If a payment was never sent because the circuit breaker of its bank was open for all 3 tries, then the proxy shall report "not paid". |
| B13 | If a payment was not sent 10 minutes after `SEND_TO_BANK` began to wait, then the scheduler shall ask the proxy to cancel it, and the money shall be returned only on `CNCL`. |
| B14 | If the proxy does not answer within those 10 minutes, then the scheduler shall call a person. |
| B15 | When a bank reports a result to its webhook, the proxy shall check the signature, and handle the result as it handles a reply to a call. |
| B16 | When a bank says that a payment failed, the proxy shall ask it for the status, and report "not paid" only when that says so too. If the payment was sent more than once, then the proxy shall treat "failed" as in progress until the time of B24 has passed since the last send. |
| B17 | If an answer disagrees with the final result that is saved, then the proxy shall keep that result, save the answer, and call a person. |
| B18 | While a bank says that a payment is in progress, the proxy shall not send it again. |
| B19 | When the transfer service repeats a payment, the proxy shall send nothing new, and answer with what it has. |
| B20 | If a payment comes again with the same id and another amount or receiver, then the proxy shall answer with an error, and send nothing. |
| B21 | When a bank repeats a webhook message, the proxy shall change nothing, and give the same reply. |
| B22 | The `bank-proxy` library shall have no code of a certain bank. The project of a bank shall add only its `BankTranslator` and its settings. |
| B23 | If a bank answers with a code that the translator does not know, then the proxy shall treat the payment as in progress, and report the code in an `ERROR` log. |
| B28 | When a bank sends money back, the proxy shall give the return to the transfer service, and repeat it with the retry rule until the transfer service has saved it. |

## Service levels

Targets to confirm with the first measurements. The project has no traffic yet.

| Signal | Target |
|---|---|
| New transfers that get the ledger's answer in the request | 99.9% |
| Bank events and payment dates carried out within 10 seconds, while the ledger is up | 99.9% |
| New transfers without an answer in the request carried out within 1 minute, while the ledger is up | 99.9% |
| Oldest waiting step | under 10 minutes after an outage of up to 5 minutes ends. A longer outage takes about as long again to settle at 100 transfers a second. Past the limit of its step, a person looks |

The apps only report the metrics. Alarms belong to the deployment. [The dashboard](decisions.md#the-dashboard) says which metric shows each target.

## Out of scope

See [decisions.md](decisions.md#out-of-scope).
