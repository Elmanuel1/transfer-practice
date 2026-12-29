import grpc from 'k6/net/grpc';
import { sleep } from 'k6';

// The apps that call the ledger. Each caller makes one call at a time, and writes a line for each answer:
// what it asked, the id, the sender, the receiver, when it had the answer, how long that took in milliseconds, how many
// calls it needed, and the outcome.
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
  client.loadProtoset('/descriptors/main.protoset');
  return { client, port, connected: false };
};
const writers = [connect(9190), connect(9191)];
// Each caller loads the contract once for each app, so without reads it leaves these out.
const readers = READERS > 0 ? [connect(9290), connect(9291)] : [];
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

function tell(asked, id, sender, receiver, started, calls, outcome) {
  const now = Date.now();
  console.log([asked, id, sender, receiver, now, now - started, calls, outcome].join('\t'));
}

// No answer means the same request again, to the other instance.
function record(asked, sender, receiver, request) {
  const id = `${NAME}_${__VU}_${__ITER}`;
  const started = Date.now();
  let calls = 0;
  while (Date.now() - started < GIVE_UP_AFTER) {
    calls += 1;
    const response = call(writers[writer], 'Ledger/Record', { product: 'TRANSFER', client_id: id, ...request });
    if (response) {
      tell(asked, id, sender, receiver, started, calls, response.answer.outcome);
      return;
    }
    writer = 1 - writer;
    sleep(0.05);
  }
  tell(asked, id, sender, receiver, started, calls, 'GAVE_UP');
}

const customer = () => `customer_${1 + Math.floor(Math.random() * (CUSTOMERS / 2))}`;
const otherCustomer = () => `customer_${CUSTOMERS / 2 + 1 + Math.floor(Math.random() * (CUSTOMERS / 2))}`;

// The amounts and the fee are in setup.sql too, with what the ledger must have for each of these.
function pay(asked, receivedAmount, receiverCurrency) {
  const sender = customer();
  const receiver = otherCustomer();
  record(asked, sender, receiver, { pay: {
    sender_account_id: sender, sent_amount: '10.00', fee: '0.10', sender_currency: 'USD',
    receiver_account_id: receiver, received_amount: receivedAmount, receiver_currency: receiverCurrency,
  } });
}

export const one_currency = () => pay('pay', '10.00', 'USD');
export const two_currencies = () => pay('pay_and_exchange', '9.00', 'EUR');

export function through_a_bank() {
  const sender = customer();
  record('send', sender, 'Bob', { send: {
    sender_account_id: sender, sent_amount: '10.00', fee: '0.10', sender_currency: 'USD',
    receiver_outside: { name: 'Bob', bank: 'Bobs bank', account_number: '0123456789' }, receiver_currency: 'USD', paying_bank: 'PARTNER',
  } });
  if (__ITER % 2 === 0) {
    record('deliver', sender, 'Bob', { deliver: { received_amount: '10.00', receiver_currency: 'USD', paid_by_bank: 'PARTNER' } });
  } else {
    record('return', sender, 'Bob', { return: {} });
  }
}

export function balances() {
  const started = Date.now();
  const id = customer();
  const found = call(readers[__VU % 2], 'LedgerReader/FindBalances', { account_id: id });
  tell('read', id, id, id, started, 1, found && found.balances.length === 2 ? 'FOUND' : 'NOT_FOUND');
}

// The database refuses a change of this receiver, and so the whole batch. See setup.sql.
export function bad_request() {
  // No answer is what it expects. It asks both instances in turn, because only one of them is the writer.
  call(writers[__ITER % 2], 'Ledger/Record', {
    product: 'TRANSFER', client_id: `bad_${NAME}_${__ITER}`,
    pay: { sender_account_id: customer(), sent_amount: '10.00', fee: '0', sender_currency: 'USD',
      receiver_account_id: 'customer_full', received_amount: '10.00', receiver_currency: 'USD' },
  });
  sleep(1);
}
