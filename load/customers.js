import exec from 'k6/execution';
import http from 'k6/http';
import { sleep } from 'k6';

// Customers who ask for a quote and send it. A new one comes at a fixed rate, also when the answers are slow. Each writes a line
// for each answer: the kind of transfer, the quote, the transfer, the status, when it began to ask and had the answer, and how many
// times it had to ask again.
const { RATE, DURATION } = __ENV;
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

// The bank reads the kind in the message of a payment, and does what it says. See bank_events.sql.
// What must become of each kind is in faults_setup.sql, with these amounts.
const toCustomer = (id) => ({ counterparty: { accountId: id } });
const toSomeoneOutside = () => ({ counterparty: { name: 'Bob', accountNumber: '0123456789', bank: 'NBNKUS33' } });
const KINDS = {
  inside: toCustomer,
  exchange: (id) => ({ ...toCustomer(id), receivedCurrency: 'EUR' }),
  settled: toSomeoneOutside,
  rejected: toSomeoneOutside,
  returned: toSomeoneOutside,
  too_expensive: (id) => ({ ...toCustomer(id), amount: 2000000 }),
};

const customer = (from) => `customer_${from + Math.floor(Math.random() * (CUSTOMERS / 2))}`;

export default function () {
  const number = exec.scenario.iterationInTest;
  const kind = Object.keys(KINDS)[number % Object.keys(KINDS).length];
  const started = Date.now();
  let askedAgain = -1;

  // The answers, or none when nobody answered in time. An error of the server is no answer: it means the same request again.
  function ask(path, body, copies, isAnswer) {
    while (Date.now() - started < GIVE_UP_AFTER) {
      askedAgain += 1;
      const request = ['POST', `http://127.0.0.1:8081${path}`, JSON.stringify(body), {
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': `key_${number}` }, timeout: '5s',
      }];
      const answers = http.batch(Array(copies).fill(request)).filter(isAnswer);
      if (answers.length > 0) return answers;
      sleep(0.5);
    }
    return [];
  }
  function tell(quote, transfer, status) {
    console.log([kind, quote, transfer, status, started, Date.now(), askedAgain].join('\t'));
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
  if (answers.length === 0) tell(quote.json('id'), '', 'NO_ANSWER');
  const refusals = { 409: 'EXPIRED', 422: 'TOO_EXPENSIVE' };
  for (const answer of answers) {
    if (answer.status === 201) tell(quote.json('id'), answer.json('id'), answer.json('status'));
    else tell(quote.json('id'), '', refusals[answer.status] || `TRANSFER_${answer.status}`);
  }
}
