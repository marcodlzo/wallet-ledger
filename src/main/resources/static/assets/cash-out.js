import { cancelCashOutCode, createCashOutCode } from './api.js';
import { onAction, render, show, showFieldErrors, showNotice, whileBusy } from './dom.js';
import { onSubmit } from './form.js';
import { AMOUNT_ERROR, parseAmount, showPesos, showTime } from './format.js';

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

function showCode(slot, { code, amount, expiresAt }, onClose) {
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
  show(slot, view);
}
