import { cancelCashOutCode, createCashOutCode, getCashOutCodeStatus } from './api.js';
import { onAction, render, show, showFieldErrors, showNotice, whileBusy } from './dom.js';
import { onSubmit } from './form.js';
import { AMOUNT_ERROR, parseAmount, showPesos, showTime } from './format.js';

const CHECK_EVERY_MS = 3000;

/**
 * Lets a customer get a code that they can exchange for cash at a counter.
 *
 * @param checkAmount returns a message if the customer can't take out this amount
 */
export function startCashOut(slot, accountId, { checkAmount, onClose }) {
  const view = render('cash-out-form');
  onAction(view, 'close', onClose);
  onSubmit(view, {
    check: ({ amount }) => ({ amount: parseAmount(amount) ? null : AMOUNT_ERROR }),
    async send(values) {
      const amount = parseAmount(values.amount);
      const problem = await checkAmount(amount);
      if (problem) {
        showFieldErrors(view, { amount: problem });
      } else {
        showCode(slot, await createCashOutCode(accountId, amount), onClose);
      }
    },
    onRefused: (error) => showNotice(view, error.message),
  });
  show(slot, view);
}

function showCode(slot, { id, code, amount, expiresAt }, onClose) {
  const view = render('cash-out-code', {
    code: code.replace(/^(\d{3})/, '$1 '),
    terms: `For ${showPesos(amount)}, until ${showTime(expiresAt)}.`,
  });
  onAction(view, 'close', onClose);
  onAction(view, 'cancel', (event) => whileBusy(event.currentTarget, async () => {
    try {
      await cancelCashOutCode();
      onClose();
    } catch {
      showNotice(view, 'The code may still work. Check your connection, then cancel it again.');
    }
  }));
  show(slot, view);  watch(view, id, {
    USED: () => showUsed(slot, amount, onClose),
    EXPIRED() {
      showNotice(view, 'This code no longer works. Get a new one if you still want cash.');
      view.querySelector('.cash-code').classList.add('is-expired');
      view.querySelector('[data-action="cancel"]').hidden = true;
    },
  });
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
