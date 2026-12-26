import { blockRequester, declineMoneyRequest, payMoneyRequest } from './api.js';
import { confirmOnce } from './confirm.js';
import { render, replaceRows, show, whileBusy } from './dom.js';
import { showDay, showPesos } from './format.js';
import { showReceipt } from './payment.js';

/**
 * Lists what others ask from this person, then what they asked for. Hidden while there is nothing.
 *
 * @param nextHeading gets the focus if the last request goes away under it
 * @param handlers.onPay called with the request that the person wants to pay
 * @param handlers.onDecline called with the request that the person does not want to pay
 * @param handlers.onBlock called with a request by someone who should not ask again
 * @param handlers.onCancel called with the request that the person takes back
 */
export function showRequests(section, { toYou, byYou }, nextHeading, handlers) {
  const rows = [
    ...toYou.map((request) => toRowToYou(request, handlers)),
    ...byYou.map((request) => toRowByYou(request, handlers)),
  ];
  const isEmpty = rows.length === 0;
  replaceRows(section.querySelector('ul'), rows, isEmpty ? nextHeading : section.querySelector('h2'));
  section.hidden = isEmpty;
}

function toRowToYou(request, { onPay, onDecline, onBlock }) {
  const { person, amount, note, expiresAt } = request;
  const row = render('request-to-you', {
    title: `${person} asks for ${showPesos(amount)}`,
    note: note ?? '',
    state: `Until ${showDay(expiresAt)}`,
  });
  addAction(row, 'pay', `Pay ${showPesos(amount)} to ${person}`, () => onPay(request));
  addAction(row, 'decline', `Decline to pay ${showPesos(amount)} to ${person}`, () => onDecline(request));
  addAction(row, 'block', `Block ${person}`, () => onBlock(request));
  return row;
}

function toRowByYou(request, { onCancel }) {
  const { person, amount, note, status, expiresAt } = request;
  const row = render('request-by-you', {
    title: `You asked ${person} for ${showPesos(amount)}`,
    note: note ?? '',
    state: describeState(status, expiresAt),
  });
  addAction(row, 'cancel', `Cancel your request for ${showPesos(amount)} to ${person}`, () => onCancel(request));
  row.querySelector('[data-action="cancel"]').hidden = status !== 'OPEN';
  return row;
}

/** @param label says which request the button is about, for people who can't see the row around it */
function addAction(row, name, label, handler) {
  const button = row.querySelector(`[data-action="${name}"]`);
  button.setAttribute('aria-label', label);
  button.addEventListener('click', () => whileBusy(button, handler));
}

/**
 * Shows a request to pay, and pays it if the person confirms.
 *
 * @param accountId the account that pays
 * @param onPosted called after the money moved
 * @param onUnknown called when the person leaves without knowing whether it did
 * @param onClose called when the person leaves this step
 */
export function startPayingRequest(slot, { id, person, amount, note }, accountId, { onPosted, onUnknown, onClose }) {
  const view = render('request-review', { person, amount: showPesos(amount), note: note ?? '' });
  view.querySelector('[data-field="note"]').hidden = !note;
  confirmOnce(view, {
    label: `Pay ${showPesos(amount)}`,
    send: (idempotencyKey) => payMoneyRequest(id, accountId, idempotencyKey),
    onDone(receipt) {
      showReceipt(slot, { onClose }, receipt, person);
      onPosted();
    },
    onBack: onClose,
    onClose: onUnknown,
    explain,
  });
  show(slot, view);
}

/**
 * Asks for a confirmation, then declines a request.
 *
 * @param onDeclined called after the request was declined
 * @param onClose called when the person leaves this step without declining
 */
export function startDeclining(slot, { id, person, amount, note }, { onDeclined, onClose }) {
  const view = render('decline-review', { person, amount: showPesos(amount), note: note ?? '' });
  view.querySelector('[data-field="note"]').hidden = !note;
  confirmOnce(view, {
    label: 'Decline',
    // Needs no key: declining a request twice changes nothing.
    send: () => declineMoneyRequest(id),
    onDone: onDeclined,
    onBack: onClose,
    onClose,
    explain: (error) => error.message,
  });
  show(slot, view);
}

/**
 * Asks for a confirmation, then blocks the person who made a request.
 *
 * @param onClose called when the person leaves this step, also after the block
 */
export function startBlocking(slot, { id, person }, { onClose }) {
  const view = render('block-review', { title: `Block ${person}?` });
  confirmOnce(view, {
    label: 'Block',
    // Needs no key: blocking someone twice changes nothing.
    send: () => blockRequester(id),
    onDone: onClose,
    onBack: onClose,
    onClose,
    explain: (error) => error.message,
  });
  show(slot, view);
}

function explain(error) {
  switch (error.title) {
    case 'Insufficient funds':
      return 'Your balance is too low to pay this request.';
    case 'Daily limit reached':
      return 'This request is more than you can still send today.';
    default:
      return error.message;
  }
}

function describeState(status, expiresAt) {
  switch (status) {
    case 'PAID':
      return 'Paid';
    case 'DECLINED':
      return 'Declined';
    case 'EXPIRED':
      return 'Expired without an answer';
    default:
      return `Open until ${showDay(expiresAt)}`;
  }
}
