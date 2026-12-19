import { changePassword } from './api.js';
import { onAction, render, show, showFieldErrors, showNotice } from './dom.js';
import { onSubmit } from './form.js';

export function showSecurity(app, { goHome }) {
  const view = render('security-view');
  onAction(view, 'home', goHome);
  watchPasswordForm(view);
  show(app, view);
}

function watchPasswordForm(view) {
  const confirmation = view.querySelector('.confirmation');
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
      view.querySelector('form').reset();
      confirmation.textContent = 'Your password is changed. Your other devices are logged out.';
    },
    onRefused(error) {
      if (error.title === 'Wrong password') {
        showFieldErrors(view, { currentPassword: 'This is not your current password.' });
      } else {
        showNotice(view, error.message);
      }
    },
  });
}
