import { NoReplyError, getProfile, isLoggedIn, logOut } from './api.js';
import { showCounter } from './counter.js';
import { forgetDigits } from './digits.js';
import { onAction, release, render, show, whileBusy } from './dom.js';
import { onIdle } from './idle.js';
import {
  hideIdleWarning, hideIdleWarningAfter, hideIdleWarningUnlessPressed, showIdleWarning,
} from './idle-warning.js';
import { showLogin } from './login.js';
import { showSecurity } from './security.js';
import { showWallet } from './wallet.js';

const app = document.getElementById('app');

const navigation = {
  goHome: start,
  goToSecurity: () => showSecurity(app, navigation),
  logOut: leave,
};

// Goes up when another load starts or the login page appears, so older answers can be ignored.
let latestLoad = 0;

async function start() {
  latestLoad += 1;
  const thisLoad = latestLoad;
  const isCurrent = () => thisLoad === latestLoad;
  if (!isLoggedIn()) {
    showLoginPage();
    return;
  }
  try {
    const profile = await getProfile();
    if (!isCurrent()) {
      return;
    }
    const showHome = profile.role === 'AGENT' ? showCounter : showWallet;
    await showHome(app, profile, { ...navigation, isCurrent });
  } catch (error) {
    if (!isCurrent()) {
      return;
    }
    // After a reload there is no page to stay on, and "Loading…" would never go away.
    const isRefusedReload = error.status !== undefined && app.querySelector('.loading') !== null;
    if (error instanceof NoReplyError || isRefusedReload) {
      showOffline();
    } else if (error.status !== 401) {
      throw error;
    }
  }
}

function showOffline() {
  const view = render('offline-view');
  onAction(view, 'retry', (event) => whileBusy(event.currentTarget, start));
  onAction(view, 'logout', leave);
  show(app, view);
}

/** Nothing of the person who was logged in stays on the page, whatever it was waiting for. */
function showLoginPage(notice) {
  release();
  hideIdleWarning();
  forgetDigits();
  latestLoad += 1;
  showLogin(app, start, notice);
}

function leave() {
  logOut();
  showLoginPage();
}

onIdle({
  onLimit() {
    if (isLoggedIn()) {
      logOut();
      showLoginPage('You were logged out because nobody used the page for 5 minutes.');
    }
  },
  onWarning(isLastMinute) {
    if (isLastMinute && isLoggedIn()) {
      showIdleWarning();
    } else {
      hideIdleWarningUnlessPressed();
    }
  },
  onActivity: hideIdleWarningAfter,
});

window.addEventListener('login-expired', () => showLoginPage('Your login has expired. Log in again.'));

start();
