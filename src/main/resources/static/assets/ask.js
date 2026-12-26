import { confirmOnce } from './confirm.js';
import { onAction, render, show, showFieldErrors } from './dom.js';
import { AMOUNT_ERROR, MOBILE_NUMBER_ERROR, parseAmount, parseMobileNumber, showPesos } from './format.js';
import { offerRecentRecipients } from './recent.js';

const CLOSED = {
  PAID: 'They have paid it.',
  DECLINED: 'They declined it.',
  CANCELLED: 'You cancelled it. If you still want the money, ask again.',
  EXPIRED: 'It expired without an answer. If you still want the money, ask again.',
};

/**
 * Lets a customer ask another person for money.
 *
 * @param asker.accountId where the money should go
 * @param asker.mobileNumber the number of the customer, who can't ask themselves
 * @param unfinished see unfinishedOf
 * @param onSent called after the other person got the request
 * @param onClose called when the customer leaves these steps
 */
export function startAsking(slot, asker, { unfinished, onSent, onClose }) {
  const view = render('ask-form');
  const inputs = [...view.querySelectorAll('input')];
  const [numberInput, amountInput, noteInput] = inputs;
  offerRecentRecipients(view);

  // While the result is unknown, a change would turn "try again" into a different request.
  function lock(locked) {
    inputs.forEach((input) => { input.readOnly = locked; });
  }

  function findNumberError() {
    const mobileNumber = parseMobileNumber(numberInput.value);
    if (!mobileNumber) {
      return MOBILE_NUMBER_ERROR;
    }
    return mobileNumber === asker.mobileNumber ? 'This is your own number.' : null;
  }

  view.addEventListener('submit', (event) => event.preventDefault());
  confirmOnce(view, {
    label: 'Send request',
    check() {
      const errors = {
        mobileNumber: findNumberError(),
        amount: parseAmount(amountInput.value) ? null : AMOUNT_ERROR,
      };
      showFieldErrors(view, errors);
      return !Object.values(errors).some(Boolean);
    },
    send(idempotencyKey) {
      lock(true);
      const body = {
        accountId: asker.accountId,
        mobileNumber: parseMobileNumber(numberInput.value),
        amount: parseAmount(amountInput.value),
        note: noteInput.value.trim(),
      };
      return unfinished.send({ kind: 'ask', key: idempotencyKey, body });
    },
    forget: unfinished.forget,
    onDone(request) {
      showSent(slot, request, onClose);
      onSent();
    },
    onBack: onClose,
    onClose,
    explain(error) {
      lock(false);
      if (error.status === 404) {
        showFieldErrors(view, { mobileNumber: 'No wallet uses this number. Check that it is correct.' });
        return null;
      }
      return error.message;
    },
  });
  show(slot, view);
}

/** A retry gets the request of the first try, which can be closed by now. */
export function showSent(slot, { person, amount, status }, onClose) {
  const outcome = CLOSED[status];
  const view = render('ask-sent', {
    title: outcome ? 'This request is closed' : 'Your request is sent',
    summary: `You asked ${person} for ${showPesos(amount)}.`,
    advice: outcome ?? 'Your list of requests shows when it is paid or declined. '
      + 'Not the person you meant? Cancel it there.',
  });
  onAction(view, 'close', onClose);
  show(slot, view);
}
