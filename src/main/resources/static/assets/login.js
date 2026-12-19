import { NoReplyError, logIn, register } from './api.js';
import { onAction, render, show, showFieldErrors, showNotice, whileBusy } from './dom.js';
import { MOBILE_NUMBER_ERROR, parseMobileNumber } from './format.js';

export function showLogin(app, onLoggedIn, notice) {
  const view = render('login-view');
  showNotice(view, notice);
  onAction(view, 'switch', () => showRegister(app, onLoggedIn));
  onSubmit(view, {
    check: ({ mobileNumber, password }) => ({
      mobileNumber: parseMobileNumber(mobileNumber) ? null : MOBILE_NUMBER_ERROR,
      password: password ? null : 'Enter your password.',
    }),
    async send({ mobileNumber, password }) {
      await logIn(parseMobileNumber(mobileNumber), password);
      onLoggedIn();
    },
    onRefused(error) {
      showNotice(view, error.status === 401 ? 'The mobile number or password is incorrect.' : error.message);
    },
  });
  show(app, view);
}

function showRegister(app, onLoggedIn) {
  const view = render('register-view');
  onAction(view, 'switch', () => showLogin(app, onLoggedIn));
  onSubmit(view, {
    check: ({ fullName, mobileNumber, password }) => ({
      fullName: fullName.trim() ? null : 'Enter your full name.',
      mobileNumber: parseMobileNumber(mobileNumber) ? null : MOBILE_NUMBER_ERROR,
      password: password.length >= 12 ? null : 'Use at least 12 characters.',
    }),
    async send({ fullName, mobileNumber, password }) {
      const number = parseMobileNumber(mobileNumber);
      await register(fullName, number, password);
      await logIn(number, password);
      onLoggedIn();
    },
    onRefused(error) {
      if (error.status === 409) {
        showFieldErrors(view, { mobileNumber: 'This number already has an account. Log in instead.' });
      } else {
        showNotice(view, error.message);
      }
    },
  });
  show(app, view);
}

function onSubmit(view, { check, send, onRefused }) {
  const form = view.querySelector('form');
  form.addEventListener('submit', (event) => {
    event.preventDefault();
    whileBusy(form.querySelector('.primary'), async () => {
      const values = Object.fromEntries(new FormData(form));
      const errors = check(values);
      showNotice(view, null);
      showFieldErrors(form, errors);
      if (Object.values(errors).some(Boolean)) {
        return;
      }
      try {
        await send(values);
      } catch (error) {
        if (error instanceof NoReplyError) {
          showNotice(view, 'Can’t reach the server. Check your connection, then try again.');
        } else {
          onRefused(error);
        }
      }
    });
  });
}
