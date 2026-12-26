import grpc from 'k6/net/grpc';
import { sleep } from 'k6';

// The apps that call the ledger. Each caller makes one call at a time, and writes a line for each answer:
// what it asked, the id, when it had the answer, how long that took in milliseconds, and the outcome.
const { NAME, PAYMENTS, CALLERS, READERS, BAD_REQUESTS, DURATION } = __ENV;
const CUSTOMERS = 10000;
const GIVE_UP_AFTER = 30000;

const callers = (exec, vus) => ({ executor: 'constant-vus', exec, vus: Number(vus), duration: DURATION, gracefulStop: '40s' });
const scenarios = { payments: callers(PAYMENTS, CALLERS) };
if (READERS > 0) scenarios.reads = callers('balances', READERS);
if (BAD_REQUESTS === 'true') scenarios.bad = callers('bad_request', 1);
export const options = { scenarios };

const connect = (port) => {
  const client = new grpc.Client();
  client.load(['/proto'], 'ledger/v1/ledger.proto');
  return { client, port, connected: false };
};
const writers = [connect(9190), connect(9191)];
const readers = [connect(9290), connect(9291)];
let writer = 0;

// Undefined when there was no answer.
function call(app, method, message) {
  try {
    if (!app.connected) {
      app.client.connect(`127.0.0.1:${app.port}`, { plaintext: true, timeout: '2s' });
      app.connected = true;
    }
    const response = app.client.invoke(`ledger.v1.${method}`, message, { timeout: '2s' });
    return response.status === grpc.StatusOK ? response.message : undefined;
  } catch (_) {
    return undefined;
  }
}

function tell(asked, id, started, outcome) {
  const now = Date.now();
  console.log([asked, id, now, now - started, outcome].join('\t'));
}

// No answer means the same request again, to the other instance.
function record(asked, id, request) {
  const started = Date.now();
  while (Date.now() - started < GIVE_UP_AFTER) {
    const response = call(writers[writer], 'Ledger/Record', { product: 'TRANSFER', client_id: id, [asked]: request });
    if (response) {
      tell(asked, id, started, response.answer.outcome);
      return;
    }
    writer = 1 - writer;
    sleep(0.05);
  }
  tell(asked, id, started, 'GAVE_UP');
}

const customer = () => 1 + Math.floor(Math.random() * CUSTOMERS);
const transfer = () => `${NAME}_${__VU}_${__ITER}`;

function pay(receivedAmount, receiverCurrency) {
  const sender = customer();
  record('pay', transfer(), {
    sender_account_id: `customer_${sender}`, sent_amount: '10.00', fee: '0.10', sender_currency: 'USD',
    receiver_account_id: `customer_${(sender % CUSTOMERS) + 1}`, received_amount: receivedAmount, receiver_currency: receiverCurrency,
  });
}

export const one_currency = () => pay('10.00', 'USD');
export const two_currencies = () => pay('9.00', 'EUR');

export function through_a_bank() {
  record('send', transfer(), {
    sender_account_id: `customer_${customer()}`, sent_amount: '10.00', fee: '0.10', sender_currency: 'USD',
    receiver_outside: { name: 'Bob', bank: 'Bobs bank', account_number: '0123456789' }, receiver_currency: 'USD', paying_bank: 'PARTNER',
  });
  if (__ITER % 2 === 0) {
    record('deliver', transfer(), { received_amount: '10.00', receiver_currency: 'USD', paid_by_bank: 'PARTNER' });
  } else {
    record('return', transfer(), {});
  }
}

export function balances() {
  const started = Date.now();
  const id = `customer_${customer()}`;
  const found = call(readers[__VU % 2], 'LedgerReader/FindBalances', { account_id: id });
  tell('read', id, started, found && found.balances.length === 2 ? 'FOUND' : 'NOT_FOUND');
}

// Its receiver has the most money that a balance can have, so the database refuses the whole batch.
export function bad_request() {
  call(writers[writer], 'Ledger/Record', {
    product: 'TRANSFER', client_id: `bad_${transfer()}`,
    pay: { sender_account_id: `customer_${customer()}`, sent_amount: '10.00', fee: '0', sender_currency: 'USD',
      receiver_account_id: 'customer_full', received_amount: '10.00', receiver_currency: 'USD' },
  });
  sleep(1);
}
