import { getCounterEntries, getCounterTotals } from './api.js';
import { definePlace } from './back.js';
import { deskOf } from './desk.js';
import { canReplace, onAction, render, replaceRows, show, showNotice, whileBusy } from './dom.js';
import { showAmount, showChange, showDay, showMobileNumber, showPesos, showTime, toIsoDay } from './format.js';
import { startPayment } from './payment.js';
import { startPayOut } from './pay-out.js';
import { showReminder } from './reminder.js';
import { startReversal } from './reversal.js';
import { unfinishedOf } from './unfinished.js';

const DAY_MS = 24 * 60 * 60 * 1000;

export function showCounter(app, profile, navigation) {
  const view = render('counter-view', { mobileNumber: showMobileNumber(profile.mobileNumber) });
  const slot = view.querySelector('.desk');
  const desk = deskOf(slot, {
    // Both modes start with a form, and everything after it is something else.
    isAtRest: (part) => part.matches('form'),
    showRest: () => modes[currentMode](),
  });
  definePlace(view, {
    depth: desk.depth,
    back() {
      if (canReplace(slot) && !desk.returnToPreviousStep()) {
        desk.close();
      }
    },
  });
  const unfinished = unfinishedOf(profile.id);
  const drawerPart = view.querySelector('.drawer-part');
  const drawer = drawerPart.querySelector('.drawer');
  const daysAgo = drawerPart.querySelector('select');
  const list = view.querySelector('.entries-part');
  const rows = list.querySelector('tbody');
  const olderPart = list.querySelector('.older');
  const older = olderPart.querySelector('button');
  let currentMode;
  let shownDate;
  let latestTotals = 0;
  let oldest;
  let latestRefresh = 0;

  async function loadTotals() {
    latestTotals += 1;
    const thisLoad = latestTotals;
    const isToday = daysAgo.value === '0';
    // Calculated now, because the page may have been open since before midnight.
    const moment = Date.now() - daysAgo.value * DAY_MS;
    const date = isToday ? null : toIsoDay(moment);
    // The figures of one day must not stand under the name of another.
    if (date !== shownDate) {
      clearTotals(drawer);
      showNotice(drawerPart, null);
      shownDate = date;
    }
    const explanation = drawerPart.querySelector('[data-text="explanation"]');
    explanation.hidden = isToday;
    explanation.textContent = isToday
      ? ''
      : `${showDay(moment)}. Cash-ins taken back later count on the day they were taken back.`;
    try {
      const totals = await getCounterTotals(date);
      if (thisLoad === latestTotals) {
        showTotals(drawer, totals);
        showNotice(drawerPart, null);
      }
    } catch {
      if (thisLoad === latestTotals) {
        clearTotals(drawer);
        showNotice(drawerPart, 'Can’t load the cash drawer of this day. Try again.');
      }
    }
  }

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
  async function refreshEntries(newId) {
    latestRefresh += 1;
    const thisRefresh = latestRefresh;
    try {
      const page = await getCounterEntries();
      // A slow answer from before a posting would hide the new entry.
      if (thisRefresh !== latestRefresh) {
        return;
      }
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

  /** After a posting, so the cash drawer returns to the day on which it counts. */
  function refresh(newId) {
    daysAgo.value = '0';
    loadTotals();
    refreshEntries(newId);
  }

  function serveNextCustomer() {
    startPayment(slot, {
      title: 'Cash in for a customer',
      verb: 'Cash in',
      warning: 'Make sure the name matches. You can take a cash-in back for 15 minutes, '
        + 'but only while the customer still has the money.',
      check: () => ({}),
      post: ({ accountId, name, amount }, key) => unfinished.send({
        kind: 'cash-in', key, name, body: { accountId, amount },
      }),
      forget: unfinished.forget,
      onPosted: ({ transactionId }) => refresh(transactionId),
      closeLabel: 'Clear',
      onClose() {
        serveNextCustomer();
        remindWithCurrentEntries();
      },
    });
  }

  function servePayOut() {
    startPayOut(slot, { unfinished, onPosted: refresh, onUnknown: remindWithCurrentEntries });
  }

  /** Returns whether there was anything to show. */
  function remind() {
    const payment = unfinished.find();
    if (!payment) {
      return false;
    }
    const serveNext = () => switchTo(payment.kind === 'cash-out' ? 'pay-out' : 'cash-in');
    // First, so that the buttons above the reminder match it.
    serveNext();
    showReminder(slot, unfinished, {
      onDone: ({ transactionId }) => refresh(transactionId),
      onClose: serveNext,
    });
    return true;
  }

  /** The agent may have left a step without knowing the result, and then has to look for it. */
  function remindWithCurrentEntries() {
    if (remind()) {
      refreshEntries();
    }
  }

  function takeBack(item) {
    const finish = () => {
      desk.close();
      refresh();
    };
    desk.open(() => startReversal(slot, item, { onDone: finish, onClose: finish }));
  }

  const modes = { 'cash-in': serveNextCustomer, 'pay-out': servePayOut };
  function switchTo(mode) {
    if (!canReplace(slot)) {
      return;
    }
    if (mode === currentMode && desk.isKeepingForm()) {
      desk.close();
      return;
    }
    desk.dropForm();
    currentMode = mode;
    for (const name of Object.keys(modes)) {
      view.querySelector(`[data-action="${name}"]`).setAttribute('aria-pressed', name === mode);
    }
    modes[mode]();
  }

  onAction(view, 'cash-in', () => switchTo('cash-in'));
  onAction(view, 'pay-out', () => switchTo('pay-out'));
  daysAgo.addEventListener('change', loadTotals);
  onAction(view, 'refresh-drawer', (event) => whileBusy(event.currentTarget, loadTotals));
  onAction(view, 'older', () => whileBusy(older, loadOlderEntries));
  onAction(view, 'security', navigation.goToSecurity);
  onAction(view, 'logout', navigation.logOut);
  switchTo('cash-in');
  show(app, view);
  refresh();
  remind();
}

function showTotals(drawer, { received, paidOut, change }) {
  const figures = { received: showAmount(received), paidOut: showAmount(paidOut), change: showChange(change) };
  for (const [name, figure] of Object.entries(figures)) {
    drawer.querySelector(`[data-total="${name}"]`).textContent = figure;
  }
}

function clearTotals(drawer) {
  drawer.querySelectorAll('dd').forEach((figure) => { figure.textContent = ''; });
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
