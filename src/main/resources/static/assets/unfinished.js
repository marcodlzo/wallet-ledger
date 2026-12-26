import { askForMoney, cashIn, transfer } from './api.js';

const PREFIX = 'wallet.unfinished.';
const KEY = /^[0-9a-f]{32}$/;
const AMOUNT = /^\d+(\.\d{1,2})?$/;

const KINDS = {
  transfer: { post: transfer, fields: ['fromAccountId', 'toAccountId', 'amount', 'note'] },
  'cash-in': { post: cashIn, fields: ['accountId', 'amount'] },
  ask: { post: askForMoney, fields: ['accountId', 'mobileNumber', 'amount', 'note'] },
  // Can't be sent again from here: that takes the code of the customer, which must not be stored.
  'cash-out': { fields: [] },
};

/**
 * Remembers a payment from before it is sent until its result is known, also when this person logs
 * out or reloads the page meanwhile. Otherwise they could make it again with a new key, and pay
 * twice. It is gone when this tab closes. Each person has their own, so the next one at a shared
 * computer never sees or sends it.
 */
export function unfinishedOf(userId) {
  const name = PREFIX + userId;

  function find() {
    const payment = read(sessionStorage.getItem(name));
    if (!payment) {
      // Another version of the page may have left something else.
      sessionStorage.removeItem(name);
    }
    return payment;
  }

  function remember(payment) {
    const earlier = find();
    const sentAt = earlier?.key === payment.key ? earlier.sentAt : Date.now();
    try {
      sessionStorage.setItem(name, JSON.stringify({ ...payment, sentAt }));
    } catch {
      // The memory is full. The payment still works, and the browser asks before it leaves the page.
    }
  }

  return {
    find,

    /** For a request that can't be sent again later. The person then only hears about it. */
    remember,

    /**
     * Sends it for the first time or again.
     *
     * @param payment.kind one of the KINDS that have a post
     * @param payment.key the idempotency key
     * @param payment.name masked name of the other person, if it is known
     * @param payment.body what the server gets
     */
    send(payment) {
      remember(payment);
      return KINDS[payment.kind].post(payment.body, payment.key);
    },

    /** Leaves a later payment alone, because the answer to an earlier one can be slow. */
    forget(key) {
      if (find()?.key === key) {
        sessionStorage.removeItem(name);
      }
    },
  };
}

/** Returns null for anything that is not a whole payment. */
function read(text) {
  try {
    const payment = JSON.parse(text);
    return isComplete(payment) ? payment : null;
  } catch {
    return null;
  }
}

function isComplete(payment) {
  if (!payment || !Object.hasOwn(KINDS, payment.kind)) {
    return false;
  }
  const { key, name, sentAt, body } = payment;
  const { fields } = KINDS[payment.kind];
  const isNamed = typeof name === 'string' || !fields.length || fields.includes('mobileNumber');
  return KEY.test(key) && typeof sentAt === 'number' && !Number.isNaN(new Date(sentAt).getTime())
    && isNamed && fields.every((field) => typeof body?.[field] === 'string')
    && (!fields.includes('amount') || AMOUNT.test(body.amount));
}
