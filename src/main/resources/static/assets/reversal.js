import { reverseCashIn } from './api.js';
import { confirmOnce } from './confirm.js';
import { render, show } from './dom.js';
import { showDay, showPesos, showTime } from './format.js';

/**
 * Asks the agent to confirm, then takes back a cash-in.
 *
 * @param onDone called after the server took it back
 * @param onClose called when the agent leaves this step
 */
export function startReversal(slot, { transactionId, customer, amount, createdAt }, { onDone, onClose }) {
  const view = render('reversal-review', {
    customer,
    amount: showPesos(amount),
    date: `${showDay(createdAt)}, ${showTime(createdAt)}`,
  });
  confirmOnce(view, {
    label: `Take back ${showPesos(amount)}`,
    send: (idempotencyKey) => reverseCashIn(transactionId, idempotencyKey),
    onDone,
    onBack: onClose,
    onClose,
    explain: (error) => (error.title === 'Insufficient funds'
      ? 'The customer already spent some of this money, so it can’t be taken back here.'
      : error.message),
  });
  show(slot, view);
}
