import { cashIn, getCashIns } from './api.js';
import { onAction, render, show, showNotice } from './dom.js';
import { showAmount, showDay, showMobileNumber, showPesos, showTime } from './format.js';
import { startPayment } from './payment.js';
import { startPayOut } from './pay-out.js';
import { startReversal } from './reversal.js';

export function showCounter(app, profile, navigation) {
  const view = render('counter-view', { mobileNumber: showMobileNumber(profile.mobileNumber) });
  const desk = view.querySelector('.desk');
  const list = view.querySelector('.page-entries');

  /** @param newId the cash-in to point out, if one was just posted */
  async function refresh(newId) {
    try {
      const cashIns = await getCashIns();
      list.querySelector('tbody').replaceChildren(...cashIns.map((item) => {
        const row = toRow(item, () => takeBack(item));
        row.classList.toggle('is-new', item.transactionId === newId);
        return row;
      }));
      list.querySelector('.empty').hidden = cashIns.length > 0;
      showNotice(list, null);
    } catch {
      showNotice(list, 'Can’t load the latest cash-ins. The list may be out of date.');
    }
  }

  function serveNextCustomer() {
    startPayment(desk, {
      title: 'Cash in for a customer',
      verb: 'Cash in',
      check: () => ({}),
      post: ({ accountId, amount }, key) => cashIn({ accountId, amount }, key),
      onPosted: ({ transactionId }) => refresh(transactionId),
      closeLabel: 'Clear',
      onClose: serveNextCustomer,
    });
  }

  function takeBack(item) {
    const finish = () => {
      switchTo('cash-in');
      refresh();
    };
    startReversal(desk, item, { onDone: finish, onClose: finish });
  }

  const modes = { 'cash-in': serveNextCustomer, 'pay-out': () => startPayOut(desk) };
  function switchTo(mode) {
    for (const name of Object.keys(modes)) {
      view.querySelector(`[data-action="${name}"]`).setAttribute('aria-pressed', name === mode);
    }
    modes[mode]();
  }

  onAction(view, 'cash-in', () => switchTo('cash-in'));
  onAction(view, 'pay-out', () => switchTo('pay-out'));
  onAction(view, 'security', navigation.goToSecurity);
  onAction(view, 'logout', navigation.logOut);
  switchTo('cash-in');
  show(app, view);
  refresh();
}

function toRow({ customer, amount, createdAt, reversed }, takeBack) {
  const row = render('cash-in-row', {
    day: showDay(createdAt),
    time: showTime(createdAt),
    customer,
    status: reversed ? 'Taken back' : '',
    amount: showAmount(amount),
  });
  row.querySelector('time').dateTime = createdAt;
  row.classList.toggle('is-reversed', reversed);
  const button = row.querySelector('button');
  button.hidden = reversed;
  button.setAttribute('aria-label', `Take back ${showPesos(amount)} from ${customer}`);
  button.addEventListener('click', takeBack);
  return row;
}
