import { showSent } from './ask.js';
import { confirmOnce } from './confirm.js';
import { hold, onAction, release, render, show, showNotice } from './dom.js';
import { showDay, showMobileNumber, showPesos, showTime } from './format.js';
import { showReceipt } from './payment.js';

const TEXTS = {
  transfer: {
    title: 'Check your last payment',
    advice: 'Look for it in your entries first. If it is not there, trying again sends it now. '
      + 'Dismiss this if it is there, or if you no longer want to send it.',
    label: (amount) => `Send ${amount}`,
  },
  'cash-in': {
    title: 'Check your last cash-in',
    advice: 'Look for it in the latest entries first. If it is not there, trying again adds the money now. '
      + 'Dismiss this if it is there, or if the customer has their cash back.',
    label: (amount) => `Cash in ${amount}`,
  },
  ask: {
    title: 'Check your last request for money',
    advice: 'Look for it in your requests first. If it is not there, trying again sends it now. '
      + 'Dismiss this if it is there, or if you no longer want to send it.',
    label: () => 'Send request',
  },
};

/**
 * Shows what this person sent before they left the page without knowing the result, if anything.
 * They can send the same request again, or dismiss it.
 *
 * @param unfinished see unfinishedOf
 * @param onDone called after it went through
 * @param onClose called when the person leaves this step
 */
export function showReminder(slot, unfinished, { onDone, onClose }) {
  const payment = unfinished.find();
  if (!payment) {
    return;
  }
  if (payment.kind === 'cash-out') {
    showCashOutReminder(slot, unfinished, payment, onClose);
    return;
  }
  const { kind, key, name, sentAt, body } = payment;
  const { title, advice, label } = TEXTS[kind];
  const amount = showPesos(body.amount);
  const view = render('unfinished-review', {
    title,
    advice,
    amount,
    person: name ?? showMobileNumber(body.mobileNumber),
    note: body.note ?? '',
    date: `${showDay(sentAt)}, ${showTime(sentAt)}`,
  });
  view.querySelector('[data-field="note"]').hidden = !body.note;
  const dismiss = () => {
    unfinished.forget(key);
    onClose();
  };
  confirmOnce(view, {
    label: label(amount),
    unansweredKey: key,
    leaveLabel: 'Dismiss',
    send: () => unfinished.send(payment),
    forget: unfinished.forget,
    onDone(result) {
      if (kind === 'ask') {
        showSent(slot, result, onClose);
      } else {
        showReceipt(slot, { onClose }, result, name);
      }
      onDone(result);
    },
    onBack: onClose,
    onClose: dismiss,
    explain: (error) => `This did not go through. ${explain(error)}`,
  });
  show(slot, view);
}

/** Only the entries can tell what happened, and the used code protects against paying out twice. */
function showCashOutReminder(slot, unfinished, { key, sentAt }, onClose) {
  const view = render('unfinished-cash-out');
  showNotice(view, `This page did not show the result of a cash-out on ${showDay(sentAt)} at ${
    showTime(sentAt)}, so it may or may not have gone through.`);
  onAction(view, 'close', () => {
    release(view);
    unfinished.forget(key);
    onClose();
  });
  hold(view);
  show(slot, view);
}

function explain(error) {
  return error.title === 'Insufficient funds' ? 'Your balance is too low.' : `${error.message.replace(/\.$/, '')}.`;
}
