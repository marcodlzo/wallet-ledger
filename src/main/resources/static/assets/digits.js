import { askBeforeUnload } from './dom.js';

// The server gives every code this much time.
const LIFETIME_MS = 10 * 60_000;

let known = null;

/**
 * Remembers the digits of the last cash-out code until it ends, because the customer may look at
 * something else while they wait at the counter. Only in the memory of this page, and only for
 * this login: anyone who has the digits and the mobile number can take the money.
 */
export function rememberDigits({ id, code }) {
  known = { id, code };
  setTimeout(() => forgetDigits(id), LIFETIME_MS);
}

/** The id of the code whose digits are known, if there is one. */
export function codeWithDigits() {
  return known?.id;
}

/** Returns nothing for a code that another login asked for, because only that one got the digits. */
export function digitsOf(id) {
  return known?.id === id ? known.code : undefined;
}

/** Forgets the digits of this code, or any digits if no id is given. */
export function forgetDigits(id = known?.id) {
  if (known?.id === id) {
    known = null;
  }
}

askBeforeUnload(() => known !== null);
