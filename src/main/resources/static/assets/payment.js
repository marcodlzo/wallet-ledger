import { NoReplyError, lookUpRecipient } from './api.js';
import { onAction, render, show, showFieldErrors, showNotice, whileBusy } from './dom.js';
import {
  MOBILE_NUMBER_ERROR, parseAmount, parseMobileNumber, showDay, showMobileNumber, showPesos, showTime,
} from './format.js';

/**
 * The three steps of moving money: details, review, receipt. Customers use it to send money,
 * and agents use it to cash in.
 *
 * @param slot element that shows the steps
 * @param payment.title heading of the first step
 * @param payment.verb what the confirm button says before the amount
 * @param payment.check returns messages by field name if the details cannot work
 * @param payment.describeLimit loads a sentence about how much the person can send, if there is a limit
 * @param payment.takesNote whether the person can add a note
 * @param payment.post moves the money, given { accountId, amount, note } and the idempotency key
 * @param payment.onPosted called with the receipt and the masked name of the recipient
 * @param payment.onClose called when the person leaves the steps
 */
export function startPayment(slot, payment, typed = {}) {
  const view = render('payment-details', { title: payment.title });
  const [numberInput, amountInput, noteInput] = view.querySelectorAll('input');
  numberInput.value = typed.mobileNumber ?? '';
  amountInput.value = typed.amount ?? '';
  noteInput.value = typed.note ?? '';
  view.querySelector('[data-field="note"]').hidden = !payment.takesNote;
  onAction(view, 'close', payment.onClose);
  const limit = view.querySelector('[data-text="limit"]');
  limit.hidden = !payment.describeLimit;
  // Without an answer the form still works: the limit is checked again before the review.
  payment.describeLimit?.().then((text) => { limit.textContent = text; }, () => { limit.hidden = true; });

  async function checkDetails() {
    const mobileNumber = parseMobileNumber(numberInput.value);
    const amount = parseAmount(amountInput.value);
    const errors = {
      mobileNumber: mobileNumber ? null : MOBILE_NUMBER_ERROR,
      amount: amount ? null : 'Enter an amount like 250 or 250.50.',
      ...await payment.check(mobileNumber, amount),
    };
    showNotice(view, null);
    showFieldErrors(view, errors);
    if (Object.values(errors).some(Boolean)) {
      return;
    }
    const recipient = await lookUpRecipient(mobileNumber);
    const note = noteInput.value.trim();
    review(slot, payment, { mobileNumber, amount, note, recipient }, {
      mobileNumber: numberInput.value,
      amount: amountInput.value,
      note,
    });
  }

  view.addEventListener('submit', (event) => {
    event.preventDefault();
    whileBusy(view.querySelector('.primary'), async () => {
      try {
        await checkDetails();
      } catch (error) {
        if (error.status === 404) {
          showFieldErrors(view, { mobileNumber: 'No wallet uses this number. Check that it is correct.' });
        } else if (error instanceof NoReplyError) {
          showNotice(view, 'Can’t reach the server. No money has moved. Try again.');
        } else {
          showNotice(view, error.message);
        }
      }
    });
  });
  show(slot, view);
}

function review(slot, payment, { mobileNumber, amount, note, recipient }, typed) {
  // One key for this payment, however many times it is sent. The server acts on it once.
  const idempotencyKey = newKey();
  const view = render('payment-review', {
    name: recipient.name,
    mobileNumber: showMobileNumber(mobileNumber),
    amount: showPesos(amount),
    note,
    confirm: `${payment.verb} ${showPesos(amount)}`,
  });
  view.querySelector('[data-field="note"]').hidden = !note;
  const confirm = view.querySelector('[data-action="confirm"]');
  const back = view.querySelector('[data-action="back"]');
  let resultUnknown = false;

  back.addEventListener('click', () => {
    // Going back starts a new payment with a new key. That is only safe if this one failed.
    if (resultUnknown) {
      payment.onClose();
    } else {
      startPayment(slot, payment, typed);
    }
  });
  confirm.addEventListener('click', () => whileBusy(confirm, async () => {
    showNotice(view, null);
    back.disabled = true;
    try {
      const receipt = await payment.post({ accountId: recipient.accountId, amount, note }, idempotencyKey);
      showReceipt(slot, payment, receipt, recipient.name);
      payment.onPosted(receipt, recipient.name);
    } catch (error) {
      resultUnknown = error instanceof NoReplyError;
      confirm.textContent = resultUnknown ? 'Try again' : `${payment.verb} ${showPesos(amount)}`;
      back.textContent = resultUnknown ? 'Close' : 'Back';
      if (resultUnknown) {
        showNotice(view, 'The server did not answer, so this may or may not have gone through. '
          + 'Try again to find out. It will only go through once.');
      } else if (error.title === 'Insufficient funds') {
        showNotice(view, 'Your balance is too low for this payment. Go back and enter a smaller amount.');
      } else if (error.title === 'Daily limit reached') {
        showNotice(view, 'This payment is above your daily limit. Go back and enter a smaller amount.');
      } else {
        showNotice(view, error.message);
      }
    } finally {
      back.disabled = false;
    }
  }));
  show(slot, view);
}

function showReceipt(slot, payment, receipt, name) {
  const view = render('payment-receipt', {
    name,
    amount: showPesos(receipt.amount),
    date: `${showDay(receipt.createdAt)}, ${showTime(receipt.createdAt)}`,
    reference: receipt.transactionId,
  });
  onAction(view, 'close', payment.onClose);
  show(slot, view);
}

// Not crypto.randomUUID, which is missing when a phone opens the page over plain http.
function newKey() {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
}
