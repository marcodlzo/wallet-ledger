import { cashIn, getCashIns } from './api.js';
import { onAction, render, show, showNotice } from './dom.js';
import { showAmount, showDay, showMobileNumber, showTime } from './format.js';
import { startPayment } from './payment.js';

export function showCounter(app, profile, navigation) {
  const view = render('counter-view', { mobileNumber: showMobileNumber(profile.mobileNumber) });
  const desk = view.querySelector('.desk');
  const list = view.querySelector('.page-entries');

  /** @param newId the cash-in to point out, if one was just posted */
  async function refresh(newId) {
    try {
      const cashIns = await getCashIns();
      list.querySelector('tbody').replaceChildren(...cashIns.map((item) => toRow(item, item.transactionId === newId)));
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
      onClose: serveNextCustomer,
    });
  }

  onAction(view, 'security', navigation.goToSecurity);
  onAction(view, 'logout', navigation.logOut);
  serveNextCustomer();
  show(app, view);
  refresh();
}

function toRow({ customer, amount, createdAt }, isNew) {
  const row = render('cash-in-row', {
    day: showDay(createdAt),
    time: showTime(createdAt),
    customer,
    amount: showAmount(amount),
  });
  row.querySelector('time').dateTime = createdAt;
  row.classList.toggle('is-new', isNew);
  return row;
}
