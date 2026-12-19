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
  form.querySelectorAll('.show-password').forEach(watchShowButton);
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

/** People choose longer passwords when they can check what they typed. */
function watchShowButton(button) {
  const input = button.closest('.field').querySelector('input');
  button.addEventListener('click', () => {
    const visible = input.type === 'password';
    input.type = visible ? 'text' : 'password';
    button.textContent = visible ? 'Hide' : 'Show';
    button.setAttribute('aria-pressed', visible);
  });
}
