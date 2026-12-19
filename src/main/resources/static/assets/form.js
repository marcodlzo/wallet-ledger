import { NoReplyError } from './api.js';
import { showFieldErrors, showNotice, whileBusy } from './dom.js';

/**
 * Handles a form with one main button.
 *
 * @param check returns messages by field name if the input is wrong
 * @param send sends the values to the server
 * @param onRefused shows why the server said no
 */
export function onSubmit(view, { check, send, onRefused }) {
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
