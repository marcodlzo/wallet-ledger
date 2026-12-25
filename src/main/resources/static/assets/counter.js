import { cashIn, getCounterEntries, getCounterTotals } from './api.js';
import { canReplace, onAction, render, replaceRows, show, showNotice, whileBusy } from './dom.js';
import { showAmount, showChange, showDay, showMobileNumber, showPesos, showTime } from './format.js';
import { startPayment } from './payment.js';
import { startPayOut } from './pay-out.js';
import { startReversal } from './reversal.js';

export function showCounter(app, profile, navigation) {
  const view = render('counter-view', { mobileNumber: showMobileNumber(profile.mobileNumber) });
  const desk = view.querySelector('.desk');
  const list = view.querySelector('.page-entries');
  const rows = list.querySelector('tbody');
  const olderPart = list.querySelector('.older');
  const older = olderPart.querySelector('button');
  let oldest;
  let latestRefresh = 0;

  const entryRow = (item) => toRow(item, () => takeBack(item));

  function remember({ items, hasNext }) {
    oldest = items.at(-1)?.transactionId;
    older.hidden = !hasNext;
    showNotice(olderPart, null);
  }

  /**
   * Starts the list again at the newest entry.
   *
   * @param newId the entry to point out, if one was just posted
   */
  async function refresh(newId) {
    latestRefresh += 1;
    const thisRefresh = latestRefresh;
    try {
      const [page, totals] = await Promise.all([getCounterEntries(), getCounterTotals()]);
      // A slow answer from before a posting would hide the new entry.
      if (thisRefresh !== latestRefresh) {
        return;
      }
      showTotals(list.querySelector('.drawer'), totals);
      const newRows = page.items.map(entryRow);
      newRows.forEach((row, i) => row.classList.toggle('is-new', page.items[i].transactionId === newId));
      replaceRows(rows, newRows, list.querySelector('[data-heading="entries"]'));
      remember(page);
      list.querySelector('.empty').hidden = page.items.length > 0;
      showNotice(list, null);
    } catch {
      if (thisRefresh === latestRefresh) {
        showNotice(list, 'Can’t load the latest entries. The list may be out of date.');
      }
    }
  }

  async function loadOlderEntries() {
    const lastRow = rows.lastElementChild;
    try {
      const page = await getCounterEntries(oldest);
      // The list started again meanwhile, so these rows no longer follow the last one.
      if (!lastRow.isConnected) {
        return;
      }
      const hadFocus = document.activeElement === older;
      const newRows = page.items.map(entryRow);
      rows.append(...newRows);
      remember(page);
      if (older.hidden && hadFocus && newRows.length > 0) {
        newRows[0].tabIndex = -1;
        newRows[0].focus();
      }
    } catch {
      if (lastRow.isConnected) {
        showNotice(olderPart, 'Can’t load older entries. Try again.');
      }
    }
  }

  function serveNextCustomer() {
    startPayment(desk, {
      title: 'Cash in for a customer',
      verb: 'Cash in',
      warning: 'Make sure the name matches. You can take a cash-in back for 24 hours, '
        + 'but only while the customer still has the money.',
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

  const modes = { 'cash-in': serveNextCustomer, 'pay-out': () => startPayOut(desk, { onPosted: refresh }) };
  function switchTo(mode) {
    if (!canReplace(desk)) {
      return;
    }
    for (const name of Object.keys(modes)) {
      view.querySelector(`[data-action="${name}"]`).setAttribute('aria-pressed', name === mode);
    }
    modes[mode]();
  }

  onAction(view, 'cash-in', () => switchTo('cash-in'));
  onAction(view, 'pay-out', () => switchTo('pay-out'));
  onAction(view, 'older', () => whileBusy(older, loadOlderEntries));
  onAction(view, 'security', navigation.goToSecurity);
  onAction(view, 'logout', navigation.logOut);
  switchTo('cash-in');
  show(app, view);
  refresh();
}

function showTotals(drawer, { received, paidOut, change }) {
  const figures = { received: showAmount(received), paidOut: showAmount(paidOut), change: showChange(change) };
  for (const [name, figure] of Object.entries(figures)) {
    drawer.querySelector(`[data-total="${name}"]`).textContent = figure;
  }
}

/** The amounts are changes of the cash drawer, so a cash-out is negative. */
function toRow({ type, customer, amount, createdAt, reversed, reversible }, takeBack) {
  const isCashIn = type === 'CASH_IN';
  const row = render('counter-row', {
    day: showDay(createdAt),
    time: showTime(createdAt),
    customer,
    kind: reversed ? 'Cash in, taken back' : isCashIn ? 'Cash in' : 'Cash out',
    amount: showChange(isCashIn ? amount : `-${amount}`),
  });
  row.querySelector('time').dateTime = createdAt;
  row.classList.toggle('is-reversed', reversed);
  const button = row.querySelector('button');
  button.hidden = !reversible;
  button.setAttribute('aria-label', `Take back ${showPesos(amount)} from ${customer}`);
  button.addEventListener('click', takeBack);
  return row;
}
