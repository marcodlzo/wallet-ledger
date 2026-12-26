import { restartIdleTime } from './idle.js';

const warning = document.querySelector('.idle-warning');
let focusBefore = null;

/** Says that the person will be logged out soon. Leaves the focus alone, because they may be typing. */
export function showIdleWarning() {
  warning.hidden = false;
}

export function hideIdleWarning() {
  const hadFocus = warning.contains(document.activeElement);
  warning.hidden = true;
  if (hadFocus) {
    const next = focusBefore?.isConnected ? focusBefore : document.querySelector('#app [tabindex="-1"]');
    next?.focus({ preventScroll: true });
  }
}

/** Hides the warning, but not under a finger: the tap would go to the button behind it. */
export function hideIdleWarningAfter(event) {
  if (!event.composedPath().includes(warning)) {
    hideIdleWarning();
  }
}

warning.addEventListener('focusin', ({ relatedTarget }) => {
  focusBefore = relatedTarget;
});

warning.querySelector('button').addEventListener('click', () => {
  restartIdleTime();
  hideIdleWarning();
});
