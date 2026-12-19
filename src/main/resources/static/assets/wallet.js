import {
  NoReplyError, getAccount, getEntries, getOrOpenAccount, getTransferLimit, transfer,
} from './api.js';
import { onAction, render, show, showNotice, whileBusy } from './dom.js';
import { centavos, showAmount, showChange, showDay, showMobileNumber, showPesos, showTime } from './format.js';
import { startPayment } from './payment.js';
import { startStatement } from './statement.js';

const PAGE_SIZE = 20;

export async function showWallet(app, profile, navigation) {
  let account = await getOrOpenAccount();
  const view = render('wallet-view', {
    name: profile.fullName,
    mobileNumber: showMobileNumber(profile.mobileNumber),
  });
  const desk = view.querySelector('.desk');
  const deskAtRest = [...desk.children];
  const rows = view.querySelector('tbody');
  const older = view.querySelector('[data-action="older"]');
  // Transaction ids of the rows on the page: always the newest entries, without gaps.
  let shown = new Set();

  async function refreshBalance() {
    account = await getAccount(account.id);
    const amount = view.querySelector('.balance-amount');
    amount.textContent = showPesos(account.balance);
    amount.classList.toggle('is-long', amount.textContent.length > 12);
  }

  async function refreshEntries() {
    const { items, hasNext } = await getEntries(account.id, 0, PAGE_SIZE);
    const isFirstLoad = !view.isConnected;
    if (!items.some((entry) => shown.has(entry.transactionId))) {
      shown = new Set();
      rows.replaceChildren();
      older.hidden = !hasNext;
    }
    const newRows = items.filter((entry) => !shown.has(entry.transactionId)).map(toRow);
    newRows.forEach((row) => row.classList.toggle('is-new', !isFirstLoad));
    rows.prepend(...newRows);
    items.forEach((entry) => shown.add(entry.transactionId));
    view.querySelector('.empty').hidden = shown.size > 0;
  }

  async function loadOlderEntries() {
    const { items, hasNext } = await getEntries(account.id, Math.floor(shown.size / PAGE_SIZE), PAGE_SIZE);
    // Entries that arrived since the last load shift the pages, so skip the overlap.
    rows.append(...items.filter((entry) => !shown.has(entry.transactionId)).map(toRow));
    items.forEach((entry) => shown.add(entry.transactionId));
    older.hidden = !hasNext;
  }

  async function load(work) {
    try {
      await work();
      showNotice(view, null);
    } catch (error) {
      showNotice(view, error instanceof NoReplyError
        ? 'Can’t reach the server. What you see may be out of date.'
        : error.message);
    }
  }

  const refresh = () => load(() => Promise.all([refreshBalance(), refreshEntries()]));

  function clearDesk() {
    desk.replaceChildren(...deskAtRest);
    deskAtRest[0].focus();
    refresh();
  }

  const copy = view.querySelector('[data-action="copy"]');
  // Browsers only allow copying on https and localhost.
  copy.hidden = !navigator.clipboard;
  copy.addEventListener('click', async () => {
    await navigator.clipboard.writeText(showMobileNumber(profile.mobileNumber).replaceAll(' ', ''));
    copy.textContent = 'Copied';
    setTimeout(() => { copy.textContent = 'Copy'; }, 2000);
  });
  onAction(view, 'security', navigation.goToSecurity);
  onAction(view, 'logout', navigation.logOut);
  onAction(view, 'statement', () => startStatement(desk, account, { onClose: clearDesk }));
  onAction(view, 'refresh', (event) => whileBusy(event.currentTarget, refresh));
  onAction(view, 'older', () => whileBusy(older, () => load(loadOlderEntries)));
  onAction(view, 'send', () => startPayment(desk, {
    title: 'Send money',
    verb: 'Send',
    async check(mobileNumber, amount) {
      const errors = {};
      if (mobileNumber === profile.mobileNumber) {
        errors.mobileNumber = 'This is your own number.';
      }
      if (amount) {
        const [{ remaining }] = await Promise.all([getTransferLimit(), refreshBalance()]);
        if (centavos(amount) > centavos(account.balance)) {
          errors.amount = `You have ${showPesos(account.balance)}. Enter a smaller amount.`;
        } else if (centavos(amount) > centavos(remaining)) {
          errors.amount = `This is above your daily limit. ${describeRemaining(remaining)}`;
        }
      }
      return errors;
    },
    describeLimit: async () => describeRemaining((await getTransferLimit()).remaining),
    takesNote: true,
    post: ({ accountId, amount, note }, key) => transfer(
      { fromAccountId: account.id, toAccountId: accountId, amount, note }, key),
    onPosted: refresh,
    onClose: clearDesk,
  }));

  // Money can arrive while the page is in the background.
  document.addEventListener('visibilitychange', function refreshWhenSeen() {
    if (!view.isConnected) {
      document.removeEventListener('visibilitychange', refreshWhenSeen);
    } else if (document.visibilityState === 'visible') {
      refresh();
    }
  });

  await Promise.all([refreshBalance(), refreshEntries()]);
  show(app, view);
}

function describeRemaining(amount) {
  return centavos(amount) === 0n
    ? 'You have reached your daily limit. You can send money again after midnight.'
    : `You can send up to ${showPesos(amount)} more today.`;
}

function toRow(entry) {
  const row = render('entry-row', {
    day: showDay(entry.createdAt),
    time: showTime(entry.createdAt),
    details: describe(entry),
    note: entry.note ?? '',
    amount: showChange(entry.amount),
    balance: showAmount(entry.balanceAfter),
  });
  row.querySelector('time').dateTime = entry.createdAt;
  row.classList.toggle('is-money-in', !entry.amount.startsWith('-'));
  return row;
}

function describe(entry) {
  if (entry.type === 'CASH_IN') {
    return 'Cash in';
  }
  if (entry.type === 'REVERSAL') {
    return 'Cash-in taken back';
  }
  return entry.amount.startsWith('-') ? `Sent to ${entry.counterparty}` : `From ${entry.counterparty}`;
}
