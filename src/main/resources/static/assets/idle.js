const IDLE_LIMIT_MS = 5 * 60_000;
const LONGEST_WAIT_MS = 10 * 60_000;
const CHECK_EVERY_MS = 10_000;

let sinceActivity = startTimer();
let wait = null;
let onLimit = () => {};

/** Calls back when nobody has touched the page for five minutes, or for longer during a wait. */
export function onIdle(callback) {
  onLimit = callback;
  for (const activity of ['pointerdown', 'keydown']) {
    window.addEventListener(activity, () => {
      sinceActivity = startTimer();
    }, { capture: true });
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
  if (wait && (!wait.isWaiting() || wait.elapsed() >= wait.duration)) {
    wait = null;
  }
  if (!wait && sinceActivity() >= IDLE_LIMIT_MS) {
    sinceActivity = startTimer();
    onLimit();
  }
}

/** Uses two clocks: one can be set back while the page is open, and the other can stop while the phone sleeps. */
function startTimer() {
  const time = Date.now();
  const steadyTime = performance.now();
  return () => Math.max(Date.now() - time, performance.now() - steadyTime);
}
