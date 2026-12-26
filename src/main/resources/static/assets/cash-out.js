import { cancelCashOutCode, createCashOutCode, getCashOutCodeStatus } from './api.js';
import { digitsOf } from './digits.js';
import { hold, onAction, release, render, show, showFieldErrors, showNotice, whileBusy } from './dom.js';
import { onSubmit } from './form.js';
import { AMOUNT_ERROR, parseAmount, showPesos, showTime } from './format.js';
import { restartIdleTime, waitUntil } from './idle.js';

const CHECK_EVERY_MS = 3000;

/**
 * Lets a customer get a code that they can exchange for cash at a counter.
 *
 * @param checkAmount returns a message if the customer can't take out this amount
 * @param onCreated called with the new code, which replaces the one before it
 * @param onEnded see showCode
 */
export function startCashOut(slot, accountId, { checkAmount, onCreated, onEnded, onClose }) {
  const view = render('cash-out-form');
  const cancel = view.querySelector('[data-action="close"]');
  cancel.addEventListener('click', onClose);

  /** The code works as soon as it exists, so the customer can't leave until they see it. */
  async function createCode(amount) {
    cancel.disabled = true;
    hold(view);
    try {
      return await createCashOutCode(accountId, amount);
    } finally {
      release(view);
      cancel.disabled = false;
    }
  }

  onSubmit(view, {
    check: ({ amount }) => ({ amount: parseAmount(amount) ? null : AMOUNT_ERROR }),
    async send(values) {
      const amount = parseAmount(values.amount);
      const problem = await checkAmount(amount);
      if (!view.isConnected) {
        return;
      }
      if (problem) {
        showFieldErrors(view, { amount: problem });
      } else {
        const newCode = await createCode(amount);
        // The customer logged out meanwhile. The next person must not get the digits.
        if (!view.isConnected) {
          return;
        }
        onCreated(newCode);
        showCode(slot, newCode, { onEnded, onClose });
      }
    },
    onRefused: (error) => showNotice(view, error.message),
  });
  show(slot, view);
}

/**
 * Lets a customer watch or cancel their code.
 *
 * @param openCode.code the digits, if this page knows them
 * @param onEnded called with the id once the code no longer works, even if the slip was closed before
 */
export function showCode(slot, { id, code, amount, expiresAt }, { onEnded, onClose }) {
  const view = render('cash-out-code', {
    code: code?.replace(/^(\d{3})/, '$1 ') ?? '',
    terms: `For ${showPesos(amount)}, until ${showTime(expiresAt)}.`,
    reminder: code
      ? 'You can see this code again with View in your wallet, until you log out or reload the page.'
      : 'The code can’t be shown again. If you don’t have it, cancel it and get a new one. '
        + 'If you did not ask for this code, change your password under Security.',
  });
  const digits = view.querySelector('.cash-code');
  digits.hidden = !code;
  const cancel = view.querySelector('[data-action="cancel"]');

  function showEnded(message) {
    showNotice(view, message);
    digits.classList.add('is-expired');
    view.querySelector('[data-text="reminder"]').hidden = true;
    cancel.hidden = true;
  }

  const handlers = {
    USED() {
      onEnded(id);
      // A cancellation that still waits for its answer must not keep this from the customer.
      release(view);
      showUsed(slot, amount, onClose);
      // After a long wait, the login page would replace this at once.
      restartIdleTime();
    },
    EXPIRED() {
      onEnded(id);
      showEnded('This code no longer works. Get a new one if you still want cash.');
    },
  };

  onAction(view, 'close', onClose);
  cancel.addEventListener('click', () => whileBusy(cancel, async () => {
    hold(view);
    let status;
    try {
      await cancelCashOutCode();
      onEnded(id);
      // The server says yes even if the agent used the code first, and then cash is due.
      status = await getCashOutCodeStatus(id).catch(() => null);
    } catch {
      if (!cancel.hidden) {
        showNotice(view, 'The code may still work. Check your connection, then cancel it again.');
      }
      return;
    } finally {
      release(view);
    }
    if (!view.isConnected) {
      return;
    }
    if (status === 'USED') {
      handlers.USED();
    } else if (status === 'EXPIRED') {
      onClose();
    } else if (!cancel.hidden) {
      // The page keeps asking, so this stays only until there is an answer.
      showEnded('This code no longer works, but the agent may have used it before you cancelled. '
        + `If your balance went down by ${showPesos(amount)}, the agent should give you the cash.`);
    }
  }));
  show(slot, view);
  // The customer may stand in a queue, but only needs the page there if it has the digits. Also after
  // this slip is closed, because they can open it again.
  if (code) {
    waitUntil(expiresAt, () => digitsOf(id) !== undefined);
  }
  watch(view, id, handlers);
}

/** Asks for the status of the code while the customer looks at it, until it can no longer change. */
async function watch(view, id, handlers) {
  while (view.isConnected) {
    await new Promise((resolve) => { setTimeout(resolve, CHECK_EVERY_MS); });
    if (document.hidden) {
      continue;
    }
    // Without an answer the code stays on the page, because it may still work.
    const status = await getCashOutCodeStatus(id).catch(() => 'OPEN');
    if (view.isConnected && handlers[status]) {
      handlers[status]();
      return;
    }
  }
}

function showUsed(slot, amount, onClose) {
  const view = render('cash-out-used', { instruction: `The agent should now give you ${showPesos(amount)}.` });
  onAction(view, 'close', onClose);
  show(slot, view);
}
