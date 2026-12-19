import { cashIn } from './api.js';
import { onAction, render, show } from './dom.js';
import { showAmount, showDay, showMobileNumber, showTime } from './format.js';
import { startPayment } from './payment.js';

export function showCounter(app, profile, navigation) {
  const view = render('counter-view', { mobileNumber: showMobileNumber(profile.mobileNumber) });
  const desk = view.querySelector('.desk');

  function addRow(receipt, name) {
    const row = render('entry-row', {
      day: showDay(receipt.createdAt),
      time: showTime(receipt.createdAt),
      details: name,
      amount: showAmount(receipt.amount),
    });
    row.querySelector('time').dateTime = receipt.createdAt;
    row.querySelector('.entry-balance').remove();
    row.classList.add('is-new');
    view.querySelector('tbody').prepend(row);
    view.querySelector('.empty').hidden = true;
  }

  function serveNextCustomer() {
    startPayment(desk, {
      title: 'Cash in for a customer',
      verb: 'Cash in',
      check: () => ({}),
      post: ({ accountId, amount }, key) => cashIn({ accountId, amount }, key),
      onPosted: addRow,
      onClose: serveNextCustomer,
    });
  }

  onAction(view, 'security', navigation.goToSecurity);
  onAction(view, 'logout', navigation.logOut);
  serveNextCustomer();
  show(app, view);
}
