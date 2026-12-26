import {
  NoReplyError, changePassword, closeSession, getBlockedPeople, getLoginActivity, getOpenCashOutCode, getSessions,
  unblock,
} from './api.js';
import { definePlace } from './back.js';
import { codeWithDigits, forgetDigits } from './digits.js';
import {
  onAction, render, replaceRows, revealNotice, show, showFieldErrors, showNotice, whileBusy,
} from './dom.js';
import { onSubmit } from './form.js';
import { showDay, showDevice, showTime } from './format.js';

export function showSecurity(app, { goHome }) {
  const view = render('security-view');
  onAction(view, 'home', (event) => whileBusy(event.currentTarget, goHome));
  definePlace(view, { depth: () => 1, back: goHome });
  watchPasswordForm(view);
  show(app, view);
  showDevices(view);
  showLogins(view);
  showBlockedPeople(view);
}

/** Returns the sessions, or null if they can't be loaded. */
async function showDevices(view) {
  try {
    const sessions = await getSessions();
    const list = view.querySelector('.devices');
    replaceRows(list, sessions.map((session) => toRow(view, session)), list.previousElementSibling);
    return sessions;
  } catch {
    showNotice(view, 'Can’t load your devices. Check your connection.');
    return null;
  }
}

/** The server ends the code with a login, but not if that login was already gone. */
async function forgetDigitsIfTheCodeEnded() {
  const withDigits = codeWithDigits();
  if (!withDigits) {
    return;
  }
  // Without an answer, the wallet finds out when it is shown again.
  const openCode = await getOpenCashOutCode().catch(() => ({ id: withDigits }));
  if (openCode?.id !== withDigits) {
    forgetDigits(withDigits);
  }
}

function toRow(view, { id, device, createdAt, current }) {
  const name = showDevice(device);
  const row = render('device-row', {
    device: current ? `${name} (this device)` : name,
    since: `Since ${showDay(createdAt)}, ${showTime(createdAt)}`,
  });
  const close = row.querySelector('button');
  close.setAttribute('aria-label', `Log out ${name}`);
  close.hidden = current;
  close.addEventListener('click', () => whileBusy(close, async () => {
    showNotice(view, null);
    const failure = await closeSession(id).then(() => null, (error) => error);
    if (!failure) {
      await forgetDigitsIfTheCodeEnded();
    }
    const sessions = await showDevices(view);
    if (failure instanceof NoReplyError) {
      // Only the reply may be lost, so the list knows best.
      if (sessions?.some((session) => session.id === id)) {
        showNotice(view, 'That device is still logged in. Try again.');
      }
    } else if (failure) {
      showNotice(view, failure.message);
    }
    revealNotice(view);
  }));
  return row;
}

async function showLogins(view) {
  try {
    const attempts = await getLoginActivity();
    view.querySelector('tbody').replaceChildren(...attempts.map(toLoginRow));
  } catch {
    showNotice(view, 'Can’t load your recent logins. Check your connection.');
  }
}

function toLoginRow({ successful, device, knownDevice, attemptedAt }) {
  const result = successful ? 'Logged in' : 'Wrong password';
  const row = render('login-row', {
    day: showDay(attemptedAt),
    time: showTime(attemptedAt),
    result: knownDevice ? result : `${result} on a new device`,
    // Never the text itself: a stranger can make a browser say anything, also "Call this number".
    device: showDevice(device),
  });
  row.querySelector('time').dateTime = attemptedAt;
  row.classList.toggle('is-refused', !successful);
  return row;
}

/** Returns the blocked people, or null if they can't be loaded. Hidden while there is nobody. */
async function showBlockedPeople(view) {
  try {
    const people = await getBlockedPeople();
    const section = view.querySelector('.blocked');
    const isEmpty = people.length === 0;
    const nextHeading = view.querySelector('.devices').previousElementSibling;
    replaceRows(section.querySelector('ul'), people.map((person) => toBlockedRow(view, person)),
      isEmpty ? nextHeading : section.querySelector('h2'));
    section.hidden = isEmpty;
    return people;
  } catch {
    showNotice(view, 'Can’t load the people you blocked. Check your connection.');
    return null;
  }
}

function toBlockedRow(view, { id, person, blockedAt }) {
  const row = render('blocked-row', { person, since: `Since ${showDay(blockedAt)}, ${showTime(blockedAt)}` });
  const end = row.querySelector('button');
  end.setAttribute('aria-label', `Unblock ${person}`);
  end.addEventListener('click', () => whileBusy(end, async () => {
    showNotice(view, null);
    const failure = await unblock(id).then(() => null, (error) => error);
    const people = await showBlockedPeople(view);
    if (failure instanceof NoReplyError) {
      // Only the reply may be lost, so the list knows best.
      if (people?.some((other) => other.id === id)) {
        showNotice(view, `${person} is still blocked. Try again.`);
      }
    } else if (failure) {
      showNotice(view, failure.message);
    }
    revealNotice(view);
  }));
  return row;
}

function watchPasswordForm(view) {
  const confirmation = view.querySelector('.confirmation');
  let resultUnknown = false;

  onSubmit(view, {
    check({ currentPassword, newPassword }) {
      confirmation.textContent = '';
      return {
        currentPassword: currentPassword ? null : 'Enter your current password.',
        newPassword: newPassword.length >= 12 ? null : 'Use at least 12 characters.',
      };
    },
    async send({ currentPassword, newPassword }) {
      await changePassword(currentPassword, newPassword);
      // The server also ended the cash-out code.
      forgetDigits();
      resultUnknown = false;
      view.querySelector('form').reset();
      showDevices(view);
      confirmation.textContent = 'Your password is changed. Your other devices are logged out.';
    },
    onRefused(error) {
      if (error.title === 'Wrong password') {
        showFieldErrors(view, {
          currentPassword: resultUnknown
            ? 'This is not your current password. If the last try went through, the new one is already active.'
            : 'This is not your current password.',
        });
      } else {
        showNotice(view, error.message);
      }
    },
    onNoReply() {
      resultUnknown = true;
      showNotice(view, 'The server did not answer, so your password may or may not have changed. '
        + 'Try again. If your current password is refused, the new one is already active.');
    },
  });
}
