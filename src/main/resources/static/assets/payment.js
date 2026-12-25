import { NoReplyError, lookUpRecipient } from './api.js';
import { confirmOnce } from './confirm.js';
import { onAction, render, show, showFieldErrors, showNotice, whileBusy } from './dom.js';
import {
  AMOUNT_ERROR, MOBILE_NUMBER_ERROR, parseAmount, parseMobileNumber, showDay, showMobileNumber, showPesos, showTime,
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
 * @param payment.recentRecipients loads people to choose from, if there are any
 * @param payment.takesNote whether the person can add a note
 * @param payment.warning what the review says instead of that the payment can't be undone
 * @param payment.post moves the money, given { accountId, amount, note } and the idempotency key
 * @param payment.onPosted called with the receipt
 * @param payment.closeLabel what the button that leaves the first step says, if not "Cancel"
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
  view.querySelector('[data-action="close"]').textContent = payment.closeLabel ?? 'Cancel';
  const limit = view.querySelector('[data-text="limit"]');
  limit.hidden = !payment.describeLimit;
  // Without an answer the form still works: the limit is checked again before the review.
  payment.describeLimit?.().then((text) => { limit.textContent = text; }, () => { limit.hidden = true; });
  payment.recentRecipients?.().then((people) => {
    view.querySelector('.recent').append(...people.map((person) => toButton(person, () => {
      numberInput.value = showMobileNumber(person.mobileNumber);
      amountInput.focus();
    })));
  }, () => {});

  async function checkDetails() {
    const mobileNumber = parseMobileNumber(numberInput.value);
    const amount = parseAmount(amountInput.value);
    const errors = {
      mobileNumber: mobileNumber ? null : MOBILE_NUMBER_ERROR,
      amount: amount ? null : AMOUNT_ERROR,
      ...await payment.check(mobileNumber, amount),
    };
    showNotice(view, null);
    showFieldErrors(view, errors);
    if (Object.values(errors).some(Boolean)) {
      return;
    }
    const recipient = await lookUpRecipient(mobileNumber);
    // The person left while the server was looking.
    if (!view.isConnected) {
      return;
    }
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

function toButton({ name, mobileNumber }, choose) {
  const button = render('recent-recipient', { name, mobileNumber: showMobileNumber(mobileNumber) });
  button.addEventListener('click', choose);
  return button;
}

function review(slot, payment, { mobileNumber, amount, note, recipient }, typed) {
  const view = render('payment-review', {
    name: recipient.name,
    mobileNumber: showMobileNumber(mobileNumber),
    amount: showPesos(amount),
    note,
    ...(payment.warning && { warning: payment.warning }),
  });
  view.querySelector('[data-field="note"]').hidden = !note;
  confirmOnce(view, {
    label: `${payment.verb} ${showPesos(amount)}`,
    send: (idempotencyKey) => payment.post({ accountId: recipient.accountId, amount, note }, idempotencyKey),
    onDone(receipt) {
      showReceipt(slot, payment, receipt, recipient.name);
      payment.onPosted(receipt);
    },
    onBack: () => startPayment(slot, payment, typed),
    onClose: payment.onClose,
    explain,
  });
  show(slot, view);
}

function explain(error) {
  switch (error.title) {
    case 'Insufficient funds':
      return 'Your balance is too low for this payment. Go back and enter a smaller amount.';
    case 'Daily limit reached':
      return 'This payment is above your daily limit. Go back and enter a smaller amount.';
    default:
      return error.message;
  }
}

/** @param payment only its onClose is used */
export function showReceipt(slot, payment, receipt, name) {
  const view = render('payment-receipt', {
    name,
    amount: showPesos(receipt.amount),
    date: `${showDay(receipt.createdAt)}, ${showTime(receipt.createdAt)}`,
    reference: receipt.transactionId,
  });
  onAction(view, 'close', payment.onClose);
  show(slot, view);
}
