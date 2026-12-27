import exec from 'k6/execution';
import http from 'k6/http';
import { sleep } from 'k6';

// Customers who ask for a quote and send it. A new one comes at a fixed rate, also when the answers are slow. Each writes a line
// for each answer: the kind of transfer, the quote, the transfer, the status, when it began to ask and had the answer, and how many
// times it had to ask again.
// API_PORTS are the ports of the instances of transfer-service. With LATER, some payments are for a later day.
const { RATE, DURATION, API_PORTS, LATER } = __ENV;
const PORTS = API_PORTS.split(' ');
const CONNECTION_REFUSED = 1212;
const CUSTOMERS = 10000;
const GIVE_UP_AFTER = 80000;

export const options = {
  scenarios: {
    transfers: {
      executor: 'constant-arrival-rate', rate: Number(RATE), duration: DURATION, preAllocatedVUs: 1600, gracefulStop: '90s',
    },
  },
  thresholds: { dropped_iterations: ['count==0'] },
};

// The bank reads the kind in the message of a payment, and does what it says. See FictionalBankApp.
// What must become of each kind is in faults_setup.sql, with these amounts.
const toCustomer = (id) => ({ counterparty: { accountId: id } });
const toSomeoneOutside = () => ({ counterparty: { name: 'Bob', accountNumber: '0123456789', bank: 'NBNKUS33' } });
const KINDS = {
  inside: toCustomer,
  exchange: (id) => ({ ...toCustomer(id), receivedCurrency: 'EUR' }),
  settled: toSomeoneOutside,
  rejected: toSomeoneOutside,
  returned: toSomeoneOutside,
  cancelled: toSomeoneOutside,
  too_expensive: (id) => ({ ...toCustomer(id), amount: 2000000 }),
};
if (LATER === 'true') {
  const paymentDate = new Date(Date.now() + 2 * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
  KINDS.later_inside = (id) => ({ ...toCustomer(id), paymentDate });
  KINDS.later_settled = () => ({ ...toSomeoneOutside(), paymentDate });
}

const customer = (from) => `customer_${from + Math.floor(Math.random() * (CUSTOMERS / 2))}`;

export default function () {
  const number = exec.scenario.iterationInTest;
  const kind = Object.keys(KINDS)[number % Object.keys(KINDS).length];
  const started = Date.now();
  let askedAgain = -1;

  // An instance that does not run gets no request, so the next one is asked at once, as a load balancer does.
  function send(path, params, copies) {
    let answers = [];
    for (let i = 0; i < PORTS.length; i += 1) {
      const url = `http://127.0.0.1:${PORTS[(number + i) % PORTS.length]}${path}`;
      answers = http.batch(Array(copies).fill(['POST', url, ...params]));
      if (answers.some(({ error_code: error }) => error !== CONNECTION_REFUSED)) break;
    }
    return answers;
  }
  // The answers, or none when nobody answered in time. An error of the server is no answer: it means the same request again.
  function ask(path, body, copies, isAnswer) {
    while (Date.now() - started < GIVE_UP_AFTER) {
      askedAgain += 1;
      const params = [JSON.stringify(body), {
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `key_${number}` }, timeout: '5s',
      }];
      const answers = send(path, params, copies).filter(isAnswer);
      if (answers.length > 0) return answers;
      sleep(0.5);
    }
    return [];
  }
  function tell(quote, transfer, status, answered = Date.now()) {
    console.log([kind, quote, transfer, status, started, answered, askedAgain].join('\t'));
  }

  // A copy of a quote can get 409 while the first one is being saved.
  const [quote] = ask('/quotes', {
    accountId: customer(1), amount: 10, currency: 'USD', message: kind, ...KINDS[kind](customer(CUSTOMERS / 2 + 1)),
  }, 1, ({ status }) => status >= 200 && status < 500 && status !== 409);
  if (!quote || quote.status !== 201) {
    tell('', '', quote ? `QUOTE_${quote.status}` : 'NO_ANSWER');
    return;
  }

  askedAgain -= 1;
  // Some customers press the button twice.
  const answers = ask('/transfers', { quoteId: quote.json('id') }, number % 5 === 0 ? 2 : 1, ({ status }) => status >= 200 && status < 500);
  const answered = Date.now();
  const created = answers.find(({ status }) => status === 201);
  // Some cancel before the bank has the payment, some while it has it, and some just when it pays. A transfer that has ended is 409.
  if (kind === 'cancelled' && created) {
    sleep(Math.floor(number / Object.keys(KINDS).length) % 3);
    askedAgain -= 1;
    const cancelled = ask(`/transfers/${created.json('id')}/cancellation-requests`, null, 1, ({ status }) => status === 202 || status === 409);
    if (cancelled.length === 0) tell(quote.json('id'), created.json('id'), 'NOT_CANCELLED');
  }

  if (answers.length === 0) tell(quote.json('id'), '', 'NO_ANSWER');
  const refusals = { 409: 'EXPIRED', 422: 'TOO_EXPENSIVE' };
  for (const answer of answers) {
    if (answer.status === 201) tell(quote.json('id'), answer.json('id'), answer.json('status'), answered);
    else tell(quote.json('id'), '', refusals[answer.status] || `TRANSFER_${answer.status}`, answered);
  }
}
