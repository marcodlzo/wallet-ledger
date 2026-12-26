const IDLE_LIMIT_MS = 5 * 60_000;
const WARNING_MS = 60_000;
const LONGEST_WAIT_MS = 10 * 60_000;
const CHECK_EVERY_MS = 10_000;

let sinceActivity = startTimer();
let wait = null;
let onLimit = () => {};
let onWarning = () => {};

/**
 * Watches whether someone uses the page.
 *
 * @param handlers.onLimit called when nobody did for five minutes, or for longer during a wait
 * @param handlers.onWarning called again and again before that: with true in the last minute, else with false
 * @param handlers.onActivity called with the event when someone does
 */
export function onIdle(handlers) {
  ({ onLimit, onWarning } = handlers);
  // A screen reader can click without a key or a pointer.
  for (const activity of ['pointerdown', 'keydown', 'wheel', 'click']) {
    window.addEventListener(activity, (event) => {
      // The limit may have passed while the computer slept, and then this can be somebody else.
      check();
      sinceActivity = startTimer();
      handlers.onActivity(event);
    }, { capture: true, passive: true });
  }
  setInterval(check, CHECK_EVERY_MS);
  // Browsers slow down timers in background tabs, so also check when the page is seen again.
  document.addEventListener('visibilitychange', check);
}

/**
 * Gives a person who waits for something until this time, even if they don't touch the page. Never
 * more than ten minutes from now, because the clock of the phone may be wrong.
 *
 * @param isWaiting returns false once there is nothing to wait for, and then the normal limit is back
 */
export function waitUntil(instant, isWaiting) {
  const duration = Math.min(new Date(instant) - Date.now(), LONGEST_WAIT_MS);
  wait = { isWaiting, duration, elapsed: startTimer() };
  setTimeout(check, duration);
}

/** For news that the person has to read, and that came without a touch of theirs. */
export function restartIdleTime() {
  sinceActivity = startTimer();
}

function check() {
  if (wait && wait.elapsed() >= wait.duration) {
    wait = null;
  } else if (wait && !wait.isWaiting()) {
    // The wait ended early, perhaps long after the last touch. There must still be time for the warning.
    const isTooLate = IDLE_LIMIT_MS - sinceActivity() < WARNING_MS;
    wait = isTooLate ? { isWaiting: () => true, duration: WARNING_MS, elapsed: startTimer() } : null;
  }
  const remaining = Math.max(IDLE_LIMIT_MS - sinceActivity(), wait ? wait.duration - wait.elapsed() : 0);
  if (remaining <= 0) {
    sinceActivity = startTimer();
    onLimit();
  } else {
    onWarning(remaining <= WARNING_MS);
  }
}

/** Uses two clocks: one can be set back while the page is open, and the other can stop while the phone sleeps. */
function startTimer() {
  const time = Date.now();
  const steadyTime = performance.now();
  return () => Math.max(Date.now() - time, performance.now() - steadyTime);
}
