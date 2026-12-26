import {
  NoReplyError, cancelMoneyRequest, getAccount, getEntries, getMoneyRequests, getOpenCashOutCode,
  getOrOpenAccount, getTransferLimit,
} from './api.js';
import { startAsking } from './ask.js';
import { definePlace } from './back.js';
import { showCode, startCashOut } from './cash-out.js';
import { deskOf } from './desk.js';
import { codeWithDigits, digitsOf, forgetDigits, rememberDigits } from './digits.js';
import {
  canReplace, onAction, render, replaceRows, revealNotice, show, showNotice, whileBusy,
} from './dom.js';
import { describe, showEntry } from './entry.js';
import { centavos, showAmount, showChange, showDay, showMobileNumber, showPesos, showTime } from './format.js';
import { startPayment } from './payment.js';
import { showReminder } from './reminder.js';
import { showRequests, startBlocking, startDeclining, startPayingRequest } from './requests.js';
import { startStatement } from './statement.js';
import { unfinishedOf } from './unfinished.js';

/** @param navigation.isCurrent returns false if the person left, or logged out, during the load */
export async function showWallet(app, profile, navigation) {
  let account = await getOrOpenAccount();
  const view = render('wallet-view', {
    name: profile.fullName,
    mobileNumber: showMobileNumber(profile.mobileNumber),
  });
  const slot = view.querySelector('.desk');
  const slotAtRest = [...slot.children];
  const desk = deskOf(slot, {
    isAtRest: (part) => slotAtRest.includes(part),
    showRest() {
      slot.replaceChildren(...slotAtRest);
      send.focus();
    },
  });
  const send = view.querySelector('[data-action="send"]');
  const confirmation = view.querySelector('.confirmation');
  const openCodeLine = view.querySelector('.open-code');
  const rows = view.querySelector('tbody');
  const older = view.querySelector('[data-action="older"]');
  const entriesHeading = view.querySelector('[data-heading="entries"]');
  const direction = view.querySelector('#direction');
  // Transaction ids of the rows on the page: always the newest entries, without gaps.
  let shown = new Set();
  let oldest;
  let openCode = null;
  let timesAskedForCode = 0;
  const endedCodes = new Set();
  const unfinished = unfinishedOf(profile.id);
  let statusTimer;
  let timesAskedForBalance = 0;
  let balanceIsFrom = 0;
  // What can still be sent today, once the open form knows it.
  let remainingToday = null;

  const entryRow = (entry) => toRow(entry, () => desk.open(
    () => showEntry(slot, entry, { onClose: closeDesk }), () => findButton(entry),
  ));

  /** The entry can be in a new row since it was opened, or no longer on the page. */
  function findButton({ transactionId }) {
    return rows.querySelector(`[data-transaction-id="${transactionId}"] button`);
  }

  async function refreshBalance() {
    timesAskedForBalance += 1;
    const asked = timesAskedForBalance;
    const answer = await getAccount(account.id);
    if (asked < balanceIsFrom) {
      return;
    }
    balanceIsFrom = asked;
    account = answer;
    const amount = view.querySelector('.balance-amount');
    amount.textContent = showPesos(account.balance);
    amount.classList.toggle('is-long', amount.textContent.length > 12);
    const sentence = slot.querySelector('[data-text="limit"]');
    if (sentence && remainingToday) {
      sentence.textContent = describeMostToSend(account.balance, remainingToday);
    }
  }

  function remember(items) {
    items.forEach((entry) => shown.add(entry.transactionId));
    oldest = items.at(-1)?.transactionId ?? oldest;
  }

  async function refreshEntries() {
    const asked = direction.value;
    const { items, hasNext } = await getEntries(account.id, asked);
    if (asked !== direction.value) {
      return;
    }
    const isFirstLoad = !view.isConnected;
    const newItems = items.filter((entry) => !shown.has(entry.transactionId));
    // Nothing in common: the filter changed, or more arrived than fits in one page. Start the list again.
    if (newItems.length === items.length) {
      shown = new Set();
      replaceRows(rows, [], entriesHeading);
      remember(items);
      older.hidden = !hasNext;
    }
    const newRows = newItems.map(entryRow);
    newRows.forEach((row) => row.classList.toggle('is-new', !isFirstLoad));
    rows.prepend(...newRows);
    newItems.forEach((entry) => shown.add(entry.transactionId));
    const isFiltered = direction.value !== 'BOTH';
    view.querySelector('[data-empty="all"]').hidden = shown.size > 0 || isFiltered;
    view.querySelector('[data-empty="filtered"]').hidden = shown.size > 0 || !isFiltered;
  }

  async function loadOlderEntries() {
    const asked = direction.value;
    const last = oldest;
    const { items, hasNext } = await getEntries(account.id, asked, last);
    // The list may have started again meanwhile, and then these rows would leave a gap.
    if (asked !== direction.value || last !== oldest) {
      return;
    }
    const hadFocus = document.activeElement === older;
    const olderRows = items.map(entryRow);
    rows.append(...olderRows);
    remember(items);
    older.hidden = !hasNext;
    // People who use a keyboard read on where the list was cut, also when the button goes away.
    if (hadFocus) {
      (olderRows[0]?.querySelector('button') ?? entriesHeading).focus();
    }
  }

  async function refreshRequests() {
    showRequests(view.querySelector('.requests'), await getMoneyRequests(), entriesHeading, {
      onPay: (request) => desk.open(() => startPayingRequest(slot, request, account.id, {
        onPosted() {
          // The form may be for the same money.
          desk.dropForm();
          refresh();
        },
        onUnknown() {
          desk.dropForm();
          closeDesk();
        },
        onClose: closeDesk,
      })),
      onDecline: (request) => desk.open(() => startDeclining(slot, request, {
        onDeclined() {
          closeDesk();
          // After the focus moved, so that screen readers don't skip it.
          confirmation.textContent = `You declined to pay ${showPesos(request.amount)} to ${request.person}`
            + (request.person.endsWith('.') ? '' : '.');
        },
        onClose: closeDesk,
      })),
      onBlock: (request) => desk.open(() => startBlocking(slot, request, { onClose: closeDesk })),
      onCancel: ({ id }) => endRequest(() => cancelMoneyRequest(id)),
    });
  }

  /** The line is part of the desk at rest, so it can't get in the way of a slip that shows the digits. */
  async function refreshOpenCode() {
    timesAskedForCode += 1;
    const asked = timesAskedForCode;
    const withDigits = codeWithDigits();
    const answer = await getOpenCashOutCode();
    // It ended, or another login replaced it.
    if (withDigits && withDigits !== answer?.id) {
      forgetDigits(withDigits);
    }
    // A slow answer from before the customer got or cancelled a code would be wrong now.
    if (asked !== timesAskedForCode) {
      return;
    }
    // The question can be older than the end of the code.
    showOpenCode(endedCodes.has(answer?.id) ? null : answer);
  }

  function showOpenCode(code) {
    openCode = code;
    if (openCode) {
      openCodeLine.querySelector('p').textContent = `You have a cash-out code for ${
        showPesos(openCode.amount)}, until ${showTime(openCode.expiresAt)}.`;
    } else if (openCodeLine.contains(document.activeElement)) {
      // Otherwise people who use a keyboard start again at the top of the page.
      send.focus();
    }
    openCodeLine.hidden = !openCode;
  }

  function onCodeCreated({ id, code, amount, expiresAt }) {
    timesAskedForCode += 1;
    rememberDigits({ id, code });
    showOpenCode({ id, amount, expiresAt });
  }

  function onCodeEnded(id) {
    endedCodes.add(id);
    forgetDigits(id);
    if (openCode?.id === id) {
      showOpenCode(null);
    }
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

  /** For the buttons and the filter in the list, which can be far below the notice. */
  async function loadFromList(work) {
    await load(work);
    revealNotice(view);
  }

  /** Tells screen readers what everyone else sees change. Goes away again before it is out of date. */
  function announce(message) {
    const status = view.querySelector('.entries-status');
    status.textContent = message;
    clearTimeout(statusTimer);
    statusTimer = setTimeout(() => { status.textContent = ''; }, 5000);
  }

  async function refreshOnRequest() {
    const asked = direction.value;
    announce('');
    await refreshAll();
    // The filter has its own news.
    if (asked !== direction.value) {
      return;
    }
    announce(`Up to date. Balance ${showPesos(account.balance)}.`);
  }

  async function applyFilter() {
    const asked = direction.value;
    announce('');
    await refreshEntries();
    if (asked === direction.value) {
      announce(describeCount(shown.size, asked, !older.hidden));
    }
  }

  const refreshAll = () => Promise.all([
    refreshBalance(), refreshEntries(), refreshRequests(), refreshOpenCode(),
  ]);
  const refresh = () => load(refreshAll);

  /** Also loads everything again after a refusal, because then the other person was faster. */
  const endRequest = (end) => loadFromList(async () => {
    try {
      await end();
    } finally {
      await refreshAll();
    }
  });

  function closeDesk() {
    desk.close();
    refresh();
  }

  definePlace(view, {
    depth: desk.depth,
    back() {
      if (canReplace(slot) && !desk.returnToPreviousStep()) {
        closeDesk();
      }
    },
  });

  const remind = () => showReminder(slot, unfinished, { onDone: refresh, onClose: closeDesk });

  /** For steps that the person can leave without knowing the result. */
  function closeDeskAndRemind() {
    if (unfinished.find() && direction.value !== 'BOTH') {
      // They have to look for it in the entries, and the filter could hide it.
      direction.value = 'BOTH';
      direction.dispatchEvent(new Event('change'));
    }
    closeDesk();
    remind();
  }

  /** Returns a message if this amount can't leave the account today. */
  async function checkAmount(amount) {
    const [{ remaining }] = await Promise.all([getTransferLimit(), refreshBalance()]);
    if (centavos(amount) > centavos(account.balance)) {
      return `You have ${showPesos(account.balance)}. Enter a smaller amount.`;
    }
    if (centavos(amount) > centavos(remaining)) {
      return `This is above your daily limit. ${describeRemaining(remaining)}`;
    }
    return null;
  }

  const copy = view.querySelector('[data-action="copy"]');
  // Browsers only allow copying on https and localhost.
  copy.hidden = !navigator.clipboard;
  copy.addEventListener('click', async () => {
    await navigator.clipboard.writeText(showMobileNumber(profile.mobileNumber).replaceAll(' ', ''));
    // Screen readers read the label of the button, never this text, so they get their own.
    const status = copy.nextElementSibling;
    copy.textContent = 'Copied';
    status.textContent = 'Your mobile number is copied.';
    setTimeout(() => {
      copy.textContent = 'Copy';
      status.textContent = '';
    }, 2000);
  });
  direction.addEventListener('change', () => {
    shown = new Set();
    // The rows on the page are still those of the old filter, so nothing can be added to them.
    oldest = undefined;
    older.hidden = true;
    loadFromList(applyFilter);
  });
  // It is about the last thing that the person did, so it goes away with the next one.
  view.addEventListener('click', () => { confirmation.textContent = ''; }, { capture: true });
  onAction(view, 'security', navigation.goToSecurity);
  onAction(view, 'logout', navigation.logOut);
  onAction(view, 'ask', () => startAsking(slot, { accountId: account.id, mobileNumber: profile.mobileNumber }, {
    unfinished, onSent: refresh, onClose: closeDeskAndRemind,
  }));
  onAction(view, 'view-code', () => showCode(slot, { ...openCode, code: digitsOf(openCode.id) }, {
    onEnded: onCodeEnded, onClose: closeDesk,
  }));
  onAction(view, 'cash-out', () => startCashOut(slot, account.id, {
    checkAmount, onCreated: onCodeCreated, onEnded: onCodeEnded, onClose: closeDesk,
  }));
  onAction(view, 'statement', () => desk.open(() => startStatement(slot, account, { onClose: closeDesk })));
  onAction(view, 'refresh', (event) => whileBusy(event.currentTarget, () => loadFromList(refreshOnRequest)));
  onAction(view, 'older', () => whileBusy(older, () => loadFromList(loadOlderEntries)));
  onAction(view, 'send', () => startPayment(slot, {
    title: 'Send money',
    verb: 'Send',
    async check(mobileNumber, amount) {
      const errors = {};
      if (mobileNumber === profile.mobileNumber) {
        errors.mobileNumber = 'This is your own number.';
      }
      if (amount) {
        errors.amount = await checkAmount(amount);
      }
      return errors;
    },
    async describeLimit() {
      remainingToday = null;
      // Without an answer about the balance, the last known one has to do.
      const [{ remaining }] = await Promise.all([getTransferLimit(), refreshBalance().catch(() => {})]);
      remainingToday = remaining;
      return describeMostToSend(account.balance, remaining);
    },
    offersRecent: true,
    takesNote: true,
    post: ({ accountId, name, amount, note }, key) => unfinished.send({
      kind: 'transfer', key, name, body: { fromAccountId: account.id, toAccountId: accountId, amount, note },
    }),
    forget: unfinished.forget,
    onPosted: refresh,
    onClose: closeDeskAndRemind,
  }));

  await refreshAll();
  if (!navigation.isCurrent()) {
    return;
  }
  show(app, view);
  remind();
  // Money can arrive while the page is in the background.
  document.addEventListener('visibilitychange', function refreshWhenSeen() {
    if (!view.isConnected) {
      document.removeEventListener('visibilitychange', refreshWhenSeen);
    } else if (document.visibilityState === 'visible') {
      refresh();
    }
  });
}

function describeMostToSend(balance, remaining) {
  return centavos(balance) < centavos(remaining) ? describeBalance(balance) : describeRemaining(remaining);
}

function describeBalance(amount) {
  return centavos(amount) === 0n
    ? 'Your wallet is empty. Add money at a cash-in counter first.'
    : `You have ${showPesos(amount)} to send.`;
}

function describeRemaining(amount) {
  return centavos(amount) === 0n
    ? 'You have reached your daily limit. You can send money again after midnight.'
    : `You can send up to ${showPesos(amount)} more today.`;
}

function describeCount(count, direction, hasOlder) {
  if (count === 0) {
    return direction === 'BOTH' ? 'No entries yet.' : 'No entries of this kind.';
  }
  if (hasOlder) {
    return `The latest ${count} entries`;
  }
  return count === 1 ? '1 entry' : `${count} entries`;
}

function toRow(entry, open) {
  const row = render('entry-row', {
    day: showDay(entry.createdAt),
    time: showTime(entry.createdAt),
    details: describe(entry),
    note: entry.note ?? '',
    amount: showChange(entry.amount),
    balance: showAmount(entry.balanceAfter),
  });
  row.dataset.transactionId = entry.transactionId;
  row.querySelector('time').dateTime = entry.createdAt;
  onAction(row, 'open', open);
  row.classList.toggle('is-money-in', !entry.amount.startsWith('-'));
  return row;
}
