# Transfers

Build an HTTP service that sends money from customer accounts through a partner bank. The bank reports back later with
events. It delivers each event at least once, so events can repeat, and they can arrive out of order.

The currencies are USD, EUR, CAD, JPY and KWD. An amount has at most the decimals of its currency, and answers always
show all of them: `10.50` USD, `150` JPY, `1.250` KWD. Data survives a restart. A new database has no customers.

## API

`POST /quotes` with header `Idempotency-Key` and body
`{"accountId","amount","currency","counterparty","receivedCurrency","paymentDate","maxRateChangePercent","message"}`.
It says what the sender pays and what the receiver gets.
- `201` with
  `{"id","accountId","amount","currency","counterparty","paymentDate","maxRateChangePercent","message","fee",
  "exchangeRate","receivedAmount","receivedCurrency","expiresAt"}`. No money moves or is held. A quote never changes.
- `amount` and `currency` are what the sender sends. The fee is a share of the amount, paid on top of it. The share is
  a setting, 1% to start. The rate moves all the time, so a quote is good for 30 seconds.
- `counterparty` is one of our accounts, `{"accountId"}`, and the money moves inside, without a bank. Or it is a person
  outside, `{"name","accountNumber","bank"}`, and the bank of the sending account sends the money. `bank` is the
  receiving bank's BIC.
- `receivedCurrency` can be left out. A person outside then receives the sender's currency. One of our
  accounts with one currency receives that one. With several, it receives what was sent, unless another is named.
- `paymentDate` can be left out, and is then today, in UTC. It can be at most 30 days ahead, which is a setting.
- `maxRateChangePercent` can be left out. It counts for a later payment date with a conversion, and says how far the
  exchange rate may fall until then: `5` is 5%, from `0` to `99.99`. A setting gives the limit for those who send none.
  It is empty to start, and then the price of the quote stays fixed.
- `message` can be left out. It is a text for the receiver, such as `Invoice 123`, of at most 140 characters.
- An account can send to itself in another currency: that is an exchange.
- A key belongs to the sending account, so two accounts can use the same key. For one account, the same key with the
  same body returns the first quote, and with another body it is `422`. A body that leaves out a field which the first one
  had, or adds one, is another body, also when the value is the one we would fill in. A copy that arrives at the same
  moment can get `409`: sent again, it returns the first quote.
- `400` for a missing key, an invalid body, a currency we do not have, or too many decimals for the currency. `404`
  when an account is unknown, so a mistyped account id never goes to a bank. `422` for a currency the account does not
  hold, the same account and currency twice, a currency pair without a rate, a payment date that has passed or is too
  far ahead, or an amount that converts to less than the smallest unit of its currency. `503` when the rates cannot be
  read.

`GET /quotes/{id}` returns the quote, also when it has expired, or `404`.

`POST /transfers` with body `{"quoteId"}` sends the money of a quote.
- `201` with `{"id","status","failure","exchangeRate","receivedAmount","quote"}`. `quote` is the whole quote, with the
  price that was promised. `exchangeRate` and `receivedAmount` are the ones that were used.
- The transfer id is a version 4 UUID. The bank gets it as the reference of the payment.
- A quote gives one transfer. Sending the same `quoteId` again returns that transfer as it is now, also when the quote
  has expired since. So this request needs no `Idempotency-Key`.
- To a person outside, the money is held: the amount and the fee lower the available balance, not the posted balance.
  Status `PENDING`, until the bank reports.
- To one of our accounts, the money moves at once. Status `COMPLETED`. A copy of the request at the same moment can get
  `PENDING`, while the first one still moves the money.
- A payment of today is sent at exactly the price of the quote, also with a limit on the rate change. So is one for the
  next day whose quote is used just after midnight, while it is still valid.
- With a later payment date, the money is held on both routes. Status `SCHEDULED`. On the day it goes to the bank
  (`PENDING`), or moves to our account a moment later (`COMPLETED`), at the price of the quote.
- With a limit on the rate change, a scheduled transfer uses the rate at the moment of sending instead, also when it is
  better. That is on the payment date, or later when the scheduler or the rates were down that day. When the rate fell by
  more than the limit, or the receiver would get less than the smallest unit of the currency, nothing is sent and the
  whole hold is released, also the fee. Status `CANCELLED`, and `failure` has the code `RATE_CHANGED`. The fee never
  changes. The rate is decided once. Until the money has moved, the transfer is still `SCHEDULED`, and shows the new price already when it goes to our account.
- `409` for an expired quote, `404` for an unknown one, or `422` when the available balance does not cover the amount
  and the fee. The transfer is then `REJECTED`, with `failure` code `AM04`. Sending the quote again returns that transfer, so a
  new try needs a new quote.
- After an error of the server, also `503`, the transfer can exist. Sending the same `quoteId` again says so. It is `PENDING` or
  `SCHEDULED` while its money has not moved yet. The service tries that again by itself for up to 4 minutes, and the transfer can still
  become `REJECTED`. After that a person has to act.

`GET /transfers/{id}` returns the transfer, or `404`. When we rejected it, or a bank rejected or returned it with a reason, it has
`"failure": {"code","description"}`.

`POST /bank-events` with body `{"eventId","transferId","type","reasonCode"}`, where type is one of:
- `SETTLED`: the money left. The posted balance goes down. Status `SETTLED`.
- `REJECTED`: the bank refused a pending transfer. The whole hold is released, also the fee. Status `REJECTED`.
- `RETURNED`: a settled transfer came back. The amount is credited again, and the fee stays with us. Status `RETURNED`.
- `reasonCode` can be left out. It is an ISO 20022 code that says why, such as `AC01`. A code we do not know is
  accepted.
- `200` when the event is accepted. The status and the balance change a moment later, both at once. A repeated event is `200` and changes nothing. The same `eventId` for another
  transfer or type is `409`.
- A `RETURNED` that arrives before its `SETTLED` is accepted with `200` and takes effect once `SETTLED` arrives:
  the transfer is `SETTLED` for a moment, and then `RETURNED`.
- `409` for an event that can never apply, such as `REJECTED` after `SETTLED`. Also `409` for one that comes before the money
  of a payment of today is held. That one does not use up its `eventId`: sent again later, it counts. `404` for an unknown transfer, and for a
  scheduled one that was not sent to the bank yet.

Each bank has its own format. `POST /bank-events` is the partner bank. `POST /bank-events/north` is North Bank, with
body `{"notificationId","payment":{"reference","status","reasonCode"}}`, where the reference is our transfer id.
`COMPLETED` is a settlement, `DECLINED` and `CANCELLED` are a rejection, `SENT_BACK` is a return, and `RECEIVED` and
`PROCESSING` are `200` and change nothing: we do not look up their reference or store their notification id.
An account sends all its transfers through one bank, the partner bank or North Bank. A bank that reports a settlement, a rejection or a return on a transfer of another bank gets `404`.
The other rules are the same for every bank, and an event id is unique only within its bank.

`GET /accounts/{id}` returns `{"id","holder","balances"}`, with one `{"currency","postedBalance","availableBalance"}`
for each currency the account holds, or `404`. `holder` is `{"name","street","postcode","town","country"}`.

`GET /accounts/{id}/ledger` returns the changes to the posted balance, newest first, as an array of
`{"transferId","amount","currency"}`. Money out is negative. For each currency, the entries plus the starting balance
always equal the posted balance.

## What matters

Correct money in every case, including two requests at the same moment. Clear code that another engineer can extend.
Tests.
