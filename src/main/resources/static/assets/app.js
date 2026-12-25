import { NoReplyError, getProfile, isLoggedIn, logOut } from './api.js';
import { showCounter } from './counter.js';
import { onAction, release, render, show } from './dom.js';
import { onIdle } from './idle.js';
import { showLogin } from './login.js';
import { showSecurity } from './security.js';
import { showWallet } from './wallet.js';

const app = document.getElementById('app');

const navigation = {
  goHome: start,
  goToSecurity: () => showSecurity(app, navigation),
  logOut: leave,
};

async function start() {
  if (!isLoggedIn()) {
    showLoginPage();
    return;
  }
  try {
    const profile = await getProfile();
    const showHome = profile.role === 'AGENT' ? showCounter : showWallet;
    await showHome(app, profile, navigation);
  } catch (error) {
    if (error instanceof NoReplyError) {
      showOffline();
    } else if (error.status !== 401) {
      throw error;
    }
  }
}

function showOffline() {
  const view = render('offline-view');
  onAction(view, 'retry', start);
  onAction(view, 'logout', leave);
  show(app, view);
}

/** Nothing of the person who was logged in stays on the page, whatever it was waiting for. */
function showLoginPage(notice) {
  release();
  showLogin(app, start, notice);
}

function leave() {
  logOut();
  showLoginPage();
}

onIdle(() => {
  if (isLoggedIn()) {
    logOut();
    showLoginPage('You were logged out because nobody used the page for 5 minutes.');
  }
});

window.addEventListener('login-expired', () => showLoginPage('Your login has expired. Log in again.'));

start();
