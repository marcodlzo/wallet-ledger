import { logIn, register } from './api.js';
import { onAction, render, show, showFieldErrors, showNotice } from './dom.js';
import { onSubmit } from './form.js';
import { MOBILE_NUMBER_ERROR, parseMobileNumber } from './format.js';

/** @param onLoggedIn loads the first page. The button stays busy until that is done. */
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
      await onLoggedIn();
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
      await onLoggedIn();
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
