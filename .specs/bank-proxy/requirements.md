# Requirements: the bank proxy, and cancelling a transfer

**Systems:** the proxy is the app of one bank, built on the library `bank-proxy`. The consumer is `transfer-consumer`, the scheduler is `scheduler`, and the transfer service is `transfer-service`.
The reasons are in [decisions.md](decisions.md), and the pull request of each requirement in [plan.md](plan.md).

**Terms:** *to call a person* is one `ERROR` log and a metric. *Sent* means that a send was saved, whether or not it reached the bank.

## The payment at the bank

| Id | Requirement |
|---|---|
| B1 | While the money of a transfer is not in transit, the consumer shall not give it to the proxy. |
| B2 | When the proxy sends a payment, it shall save `IN_PROGRESS` and the time before it sends the payment to the bank, under the lock of the row, and only while the payment has no final result and no cancellation request that is `PENDING` or `ACCEPTED`. |
| B3 | While one instance of the proxy has the claim on a payment, another instance shall not call the bank for it. |
| B4 | The proxy shall send a payment at most 3 times, always with the same id. |
| B5 | The proxy shall send a payment again only when the bank says that it does not have it, and the time in which that is not trusted has passed since the last send. |
| B6 | If the bank does not have the payment after the last send, and its setting allows a cancellation request, then the proxy shall send one. `CNCL` and `NOOR` are handled as in C12 and C13, and any other answer, or none, as in B7. |
| B7 | If the bank gives no final answer, then the proxy shall ask for the status every 5 minutes until there is one, and shall call a person 30 minutes after the first send. |
| B8 | If a payment has no result 12 hours after sending, then the proxy shall call a person again. |
| B9 | When the bank answers after a person was called, the proxy shall accept the answer. |
| B10 | While the transfer waits for the result of the proxy, the scheduler shall ask the proxy for it every 5 minutes. |
| B11 | If a result arrives while the transfer still waits for `SEND_TO_BANK`, then the consumer shall accept it. |
| B12 | If a payment was never sent because the circuit breaker of its bank was open for all 3 tries, then the proxy shall cancel it as in C25. |
| B13 | While no cancellation is `REQUESTED`, if a payment was not sent 10 minutes after `SEND_TO_BANK` began to wait, then the scheduler shall call `Cancel` of the proxy, and again every 5 minutes until the payment is final, and the money shall be returned only when the proxy says `CANCELLED`. |
| B14 | If the proxy does not answer within those 10 minutes, then the scheduler shall call a person. |
| B15 | When a bank reports a result to its webhook, the proxy shall check the signature, and handle the result as it handles a reply to a call. |
| B16 | When a bank says that a payment failed, the proxy shall ask it for the status, and report `NOT_PAID` only when that says so too. If the payment was sent more than once, then the proxy shall treat "failed" as in progress until the time of B24 has passed since the last send. |
| B17 | If an answer disagrees with the final result that is saved, then the proxy shall keep that result, save the answer, and call a person. |
| B18 | While a bank says that a payment is in progress, the proxy shall not send it again. |
| B19 | When the transfer service repeats a payment, the proxy shall send nothing new, and answer with what it has. |
| B20 | If a payment comes again with the same id and another amount or receiver, then the proxy shall answer with an error, and send nothing. |
| B21 | When a bank repeats a webhook message, the proxy shall change nothing, and give the same reply. |
| B22 | The `bank-proxy` library shall have no code of a certain bank. The app of a bank shall add only its `BankTranslator` and its settings, and the library shall use no class of it. |
| B23 | If a bank answers with a code that the translator does not know, then the proxy shall treat the payment as in progress, and report the code in an `ERROR` log. |
| B24 | The time in which "not found" is not trusted shall be a setting of each bank, with a default of 3 minutes. After each send the proxy shall wait that long before it checks, except after "failed" (B16), while a cancellation request is `PENDING` or `ACCEPTED` (C18), and right after a refusal (C13). The proxy shall treat "not found" as in progress when it asked within that time. |
| B25 | If the bank does not have the payment after the last send, and no cancellation request can be sent, because of its setting or because one was refused for another reason than `NOOR`, then the proxy shall go on polling, and call a person. |
| B26 | When the transfer service calls `Cancel` for a payment without a saved send, the proxy shall cancel it as in C25. |
| B27 | If the transfer service calls `Cancel` for a payment that was sent already, then the proxy shall change nothing, and answer with the status it has. |
| B28 | When a bank sends money back for a payment that is `IN_PROGRESS` or `PAID`, the proxy shall save the return, and list it until the transfer side has confirmed it. |
| B29 | While the proxy has a payment without a saved send, its status shall be `PENDING`. From the first send until the final result, it shall be `IN_PROGRESS`. |
| B30 | When the proxy says that a payment is `IN_PROGRESS`, the transfer service shall let the transfer wait for `RESULT`, unless a result was saved before. While the proxy says `PENDING`, the transfer shall keep waiting for `SEND_TO_BANK`. |
| B31 | If a result arrives while the transfer waits for `SEND_TO_BANK`, then the transfer service shall save what the transfer waits for next, as after `RESULT`. |
| B32 | If a payment ends as `CANCELLED` or `NOT_PAID`, and not because of a cancellation of the customer, then the transfer service shall take the transfer from `IN_PROGRESS` to `REJECTED` once the ledger has given the money back. The reason shall be the one of the bank for `NOT_PAID`, and `AB03`, `AB07` or `AB06` for `TIME_LIMIT`, `BANK_UNAVAILABLE` or `NOT_FOUND`. |
| B33 | If a status check is about another payment, or about an earlier send than the last one that is saved, then the proxy shall not send the payment again, and shall report neither `NOT_PAID` nor `CANCELLED` because of it. |
| B34 | If a bank sends money back for a payment that is `IN_PROGRESS`, then the proxy shall save `PAID` and the return in one transaction. |
| B35 | If the transfer service cancels an id that the proxy does not know, then the proxy shall save it with the amount and the currency from the call, cancel it as in C25, and refuse a payment that comes later with that id. |
| B36 | If more time than a setting has passed since a send was saved, then the proxy shall not call the bank for that send, and shall ask for the status. The setting shall be shorter than the claim, and than the time of B24. |
| B37 | When the consumer gives a payment to the proxy, the proxy shall answer once the payment is saved, and shall not wait for the bank. |
| B38 | If the proxy stops after it saved a payment and before it sent it, then another instance shall take the payment within 2 seconds. |
| B39 | If the proxy stops after it saved a send, then the next instance shall ask the bank for the status before any other send. |
| B40 | The proxy shall have a time limit for connecting to the bank, and one for the whole answer with its body, and shall treat a call that reaches one as an answer that is not known. |
| B41 | If the signature of a webhook message is wrong, or its time is more than 5 minutes away, then the proxy shall answer `401`, and change nothing. |
| B42 | When the consumer gets a message from the proxy, it shall ask the proxy for the payment, and save what the proxy answers. |
| B43 | While a return is not confirmed by the transfer side, the scheduler shall find it at the proxy every 5 minutes, and confirm it once it is saved. |
| B44 | The proxy shall write no name, address, account number or key to a log. |
| B45 | The metrics of the proxy shall show the payments by result, the sends by number, the duration of a call, the state of the breaker, the payments past a limit, and the answers that disagree. |
| B46 | When there is a standby, the proxy shall answer with a saved state only after the standby has it. This holds for a repeat and for `Find` too. |
| B47 | When the proxy gets a webhook message, it shall answer with success only after the message is saved, and with an error when it cannot save it. |
| B48 | If money comes back for a payment that is `NOT_PAID` or `CANCELLED`, then the proxy shall list no return, save the message, and call a person. |
| B49 | When the proxy saves a payment as `CANCELLED`, it shall save where that came from: `CUSTOMER`, `TIME_LIMIT`, `BANK_UNAVAILABLE` or `NOT_FOUND`. It shall also give that in its answer, the log line and the metric. |

## Cancelling

| Id | Requirement |
|---|---|
| C1 | When a customer cancels a `SCHEDULED` transfer that waits for nothing, the transfer service shall let it wait for `RETURN`, and make it `CANCELLED` once the ledger has given back the money and the fee. |
| C2 | If the ledger has not answered `SEND` yet when the customer cancels, then the transfer service shall save the wish, and let `RETURN` follow once the ledger has recorded `SEND`, also when that is confirmed late. |
| C3 | When a customer cancels a transfer again that is not finished, or that became `CANCELLED` because of the first time, the transfer service shall answer `202` with the transfer, and change nothing more. |
| C4 | If a transfer is finished, and did not become `CANCELLED` because the customer asked, then the transfer service shall answer `409`, change nothing, and not call the proxy. Finished is every status but `SCHEDULED` and the ones that a customer sees as `IN_PROGRESS`. |
| C5 | If a cancellation and the payment date meet, then only one of them shall take effect. |
| C6 | When a customer cancelled a transfer that waits for `SEND_TO_BANK` or `RESULT`, the consumer shall call `RequestCancellation` of the proxy. The scheduler shall repeat it every 5 minutes until the proxy has answered, and while the transfer waits for `SEND_TO_BANK`, until the payment is final. It shall not call `Cancel` for that transfer. |
| C7 | When the proxy gets `RequestCancellation` for a payment without a saved send, it shall cancel it as in C25. |
| C8 | When the proxy gets `RequestCancellation` for a payment with a saved send, whether or not that send got an answer, and the bank takes cancellation requests, it shall save one request with a message id of its own, and send it to the bank as soon as no call for that payment is open. |
| C9 | If the bank takes no cancellation requests, then the proxy shall answer that, and the transfer service shall show `cancellation` as `REJECTED`. |
| C10 | While a cancellation request is `PENDING` or `ACCEPTED`, the proxy shall not send the payment again. |
| C11 | If the bank does not answer a cancellation request, then the proxy shall send it again every 5 minutes with the same id. After `PDCR` it shall not send it again, and only ask for the status. |
| C12 | When the bank answers `CNCL`, the proxy shall ask for the status, and save `CANCELLED` only when that says "failed", under the same rule for more than one send as in B16, or "not found" after the time of B24. For any other answer, or none, it shall ask again. |
| C13 | When the bank answers `RJCR` with the reason `NOOR`, the proxy shall not send the payment again, and save `CANCELLED` once the status is "not found" after the time in which that is not trusted. If the bank has the payment before that, the proxy shall send one new request with a new message id. When the bank answers `RJCR` with another reason, or `NOOR` for the second time, the proxy shall save the request as `REJECTED`, ask for the status at once, and go on as without a request. |
| C14 | While the proxy has not said `CANCELLED` or `NOT_PAID`, the transfer service shall not give the money of a payment in progress back. |
| C15 | When a payment did not happen because the customer cancelled it, the transfer service shall show `CANCELLED` with the reason `CUST`. |
| C16 | If the bank paid, or the payment failed, although the customer cancelled, then the proxy shall save an open cancellation request as `REJECTED` together with the result, and the transfer service shall show `SETTLED` or `REJECTED`, with `cancellation` as `REJECTED`. |
| C17 | If an answer of the bank names an unknown payment, or another amount, then the proxy shall change nothing, and call a person. If it is for an older message id of the request, or a webhook message without one after a second message was sent, then the proxy shall save it, and change nothing. |
| C18 | While a cancellation request is `PENDING` or `ACCEPTED`, the proxy shall ask the bank for the status at once after each answer to it, every 10 seconds in the first 3 minutes after it was sent, or saved when there is no message to send, once more as soon as the time of B24 has passed since the last send, and every 5 minutes after that, until the payment is final. The three times shall be settings of each bank. |
| C19 | When the proxy says that the bank refused a cancellation that the customer asked for, the transfer service shall show `cancellation` as `REJECTED`, and leave the transfer `IN_PROGRESS`. |
| C20 | If the ledger refuses `SEND` of a transfer that the customer cancelled, then the transfer service shall show `REJECTED`, with `cancellation` as `REJECTED`. |
| C21 | If a customer cancels a transfer that is `SCHEDULED` or `IN_PROGRESS`, and that waits for `PAY`, for `DELIVER`, or for `RETURN` after a failure, then the transfer service shall answer `202` with `cancellation` as `REJECTED`, and not call the proxy. |
| C22 | If the transfer waits for `RESULT`, and the proxy has no send of that payment, then the proxy shall change nothing, and the money shall stay in transit until a person has looked. |
| C23 | If a customer cancels a `SCHEDULED` transfer that waits for `RETURN` because the rate fell too far, then the transfer service shall answer `202`, and show `CANCELLED` with the reason `CUST` in the end. |
| C24 | If the proxy has saved a cancellation request of its own when the customer cancels, then it shall send no second one, save `CUSTOMER` as where it came from, and answer with the state of the first. |
| C25 | When the proxy cancels a payment without a saved send, it shall save a cancellation request, send no payment with that id from then on, and ask the bank for the status. It shall save `CANCELLED` only when the bank says "not found", which is trusted at once, because nothing was sent. If the bank gives no answer, then the proxy shall go on asking as in C18, and call a person 30 minutes and 12 hours after the request was saved. |
| C26 | If the bank has a payment that the proxy has no saved send of, then the proxy shall save it as `IN_PROGRESS` with its last send at that moment, never send it, give no money back, and call a person. A request of a customer then goes on as in C8 or C9. Any other request never went to the bank, so the proxy shall remove it. A later "not found" is handled as after the last send (B6, B25). |
| C27 | While a cancellation request is open, `Cancel` and a repeated `RequestCancellation` shall save nothing new, keep its times and where it came from, and get its state as the answer. Only a customer changes where it came from (C24). |

## Service levels

Targets to confirm with the first measurements, at 100 payments a second.

| Signal | Target |
|---|---|
| The proxy answers `Send` | 99.9% within 200 ms |
| The bank is called after the money was taken | 99% within 2 seconds, while Kafka and the proxy are up |
| A result of the bank is on the transfer | 99% within 2 seconds after the proxy saved it |
| Payments sent to a bank twice without a "not found" between | none |
| Payments whose money went back, and that the bank paid | none |

## Out of scope

See [decisions.md](decisions.md#out-of-scope).
