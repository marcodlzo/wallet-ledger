import { payOut } from './api.js';
import { confirmOnce } from './confirm.js';
import { onAction, render, show, showFieldErrors } from './dom.js';
import { MOBILE_NUMBER_ERROR, parseMobileNumber, showPesos } from './format.js';

/**
 * Lets an agent exchange the code of a customer for cash.
 *
 * @param unfinished see unfinishedOf
 * @param onPosted called with the id of the cash-out
 * @param onUnknown called when the agent leaves without knowing the result
 */
export function startPayOut(slot, { unfinished, onPosted, onUnknown }) {
  const view = render('pay-out-form');
  const [numberInput, codeInput] = view.querySelectorAll('input');
  const readCode = () => codeInput.value.replace(/\s/g, '');
  const restart = () => startPayOut(slot, { unfinished, onPosted, onUnknown });

  // While the result is unknown, a change would turn "try again" into a different cash-out.
  function lock(locked) {
    numberInput.readOnly = locked;
    codeInput.readOnly = locked;
  }

  view.addEventListener('submit', (event) => event.preventDefault());
  confirmOnce(view, {
    label: 'Pay out',
    check() {
      const errors = {
        mobileNumber: parseMobileNumber(numberInput.value) ? null : MOBILE_NUMBER_ERROR,
        code: /^\d{6}$/.test(readCode()) ? null : 'Enter the 6 digits that the customer sees.',
      };
      showFieldErrors(view, errors);
      return !Object.values(errors).some(Boolean);
    },
    send(idempotencyKey) {
      lock(true);
      // Without the code, which is a secret.
      unfinished.remember({ kind: 'cash-out', key: idempotencyKey });
      return payOut({ mobileNumber: parseMobileNumber(numberInput.value), code: readCode() }, idempotencyKey);
    },
    forget(idempotencyKey) {
      // After a logout nobody sees the receipt, so the next login has to mention that cash may be due.
      if (view.isConnected) {
        unfinished.forget(idempotencyKey);
      }
    },
    onDone(receipt) {
      showReceipt(slot, receipt, restart);
      onPosted(receipt.transactionId);
    },
    onBack: restart,
    onClose() {
      restart();
      onUnknown();
    },
    explain(error) {
      lock(false);
      return error.title === 'Insufficient funds'
        ? 'The customer spent some of this money after getting the code. Don’t pay out any cash.'
        : `${error.message}. Don’t pay out any cash.`.replace('..', '.');
    },
  });
  show(slot, view);
}

function showReceipt(slot, { customer, amount, transactionId }, onClose) {
  const view = render('pay-out-receipt', {
    instruction: `Give ${showPesos(amount)} to ${customer}`,
    reference: transactionId,
  });
  onAction(view, 'close', onClose);
  show(slot, view);
}
