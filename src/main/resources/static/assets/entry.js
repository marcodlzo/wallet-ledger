import { onAction, render, show } from './dom.js';
import { showDay, showPesos, showTime } from './format.js';

/** Says what happened, from the point of view of the person who looks at the entry. */
export function describe({ type, amount, counterparty }) {
  if (type === 'CASH_IN') {
    return 'Cash in';
  }
  if (type === 'REVERSAL') {
    return 'Cash-in taken back';
  }
  if (type === 'CASH_OUT') {
    return 'Cash out';
  }
  return amount.startsWith('-') ? `Sent to ${counterparty}` : `From ${counterparty}`;
}

/** Shows everything about one entry, including the reference to mention when asking for help. */
export function showEntry(slot, entry, { onClose }) {
  const view = render('entry-view', {
    title: describe(entry),
    amount: showPesos(entry.amount.replace('-', '')),
    note: entry.note ?? '',
    date: `${showDay(entry.createdAt)}, ${showTime(entry.createdAt)}`,
    balance: showPesos(entry.balanceAfter),
    reference: entry.transactionId,
  });
  view.querySelector('[data-field="note"]').hidden = !entry.note;
  onAction(view, 'close', onClose);
  show(slot, view);
}
