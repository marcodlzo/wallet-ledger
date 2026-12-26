/**
 * Makes the Back button of the browser or phone close what is open before it leaves the page.
 *
 * Everything that is open has an entry in the history of the browser. The entry only says how
 * deep it is: 0 is the wallet or the counter with nothing open, 1 is for example a slip, and 2 is
 * a slip over a form that waits. After every change the history is made to match the page, so
 * that Back never needs an extra press.
 */
const app = document.getElementById('app');
const places = new WeakMap();
let isPlanned = false;
let isMoving = false;

/**
 * Says how deep the person is while this view is on the page. Other views, such as the login
 * page, have nothing to close.
 *
 * @param place.depth returns the number of times that Back has something to close
 * @param place.back closes one thing, or nothing if it has to stay
 */
export function definePlace(view, place) {
  places.set(view, place);
}

/** To call after anything was opened or closed. Several changes in a row count as one. */
export function placeChanged() {
  if (!isPlanned) {
    isPlanned = true;
    queueMicrotask(() => {
      isPlanned = false;
      matchHistory();
    });
  }
}

const currentPlace = () => places.get(app.firstElementChild);
const depthOfPage = () => currentPlace()?.depth() ?? 0;
const depthOfHistory = () => history.state?.depth ?? 0;

function matchHistory() {
  if (isMoving) {
    return;
  }
  const difference = depthOfPage() - depthOfHistory();
  if (difference < 0) {
    isMoving = true;
    history.go(difference);
  }
  for (let i = 0; i < difference; i++) {
    // Others may use this browser later, so nothing here says what was open.
    history.pushState({ depth: depthOfHistory() + 1 }, '');
  }
}

window.addEventListener('popstate', () => {
  if (isMoving) {
    // The page did this itself, and something may have been opened meanwhile.
    isMoving = false;
  } else {
    closeDownTo(depthOfHistory());
  }
  // What had to stay gets its entry back. After Forward there is nothing to show, so it is undone.
  placeChanged();
});

function closeDownTo(depth) {
  let before;
  do {
    before = depthOfPage();
    if (before > depth) {
      currentPlace().back();
    }
  } while (depthOfPage() < before);
}

// The focus decides where the page scrolls to, not the place where something was opened.
history.scrollRestoration = 'manual';
