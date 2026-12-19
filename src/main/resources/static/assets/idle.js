const IDLE_LIMIT_MS = 5 * 60_000;
const CHECK_EVERY_MS = 10_000;

/** Calls back when nobody has touched the page for five minutes. */
export function onIdle(callback) {
  let lastActivity = Date.now();
  const check = () => {
    if (Date.now() - lastActivity >= IDLE_LIMIT_MS) {
      lastActivity = Date.now();
      callback();
    }
  };
  for (const activity of ['pointerdown', 'keydown']) {
    window.addEventListener(activity, () => {
      lastActivity = Date.now();
    }, { capture: true });
  }
  setInterval(check, CHECK_EVERY_MS);
  // Browsers slow down timers in background tabs, so also check when the page is seen again.
  document.addEventListener('visibilitychange', check);
}
