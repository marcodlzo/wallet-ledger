import { placeChanged } from './back.js';

/**
 * Copies a template from index.html. Values are always set as text, never as HTML, so a
 * person named "<script>" is only a person with an odd name.
 */
export function render(templateId, texts = {}) {
  const view = document.getElementById(templateId).content.firstElementChild.cloneNode(true);
  for (const [name, text] of Object.entries(texts)) {
    view.querySelector(`[data-text="${name}"]`).textContent = text;
  }
  return view;
}

export function onAction(view, name, handler) {
  view.querySelector(`[data-action="${name}"]`).addEventListener('click', handler);
}

let held = null;

/**
 * Keeps a view on the page while it is not known what the server did. Without it, the person
 * would not hear that a payment may have gone through, and could make it again.
 */
export function hold(view) {
  held = view;
  placeChanged();
}

/** Lets the view go, or any view if none is given. */
export function release(view = held) {
  if (held === view) {
    held = null;
    placeChanged();
  }
}

export function isHolding(container) {
  return held !== null && container.contains(held);
}

const reasonsToStay = [() => held !== null];

/** @param isNeeded returns whether reloading or closing the page would lose something now */
export function askBeforeUnload(isNeeded) {
  reasonsToStay.push(isNeeded);
}

window.addEventListener('beforeunload', (event) => {
  if (reasonsToStay.some((isNeeded) => isNeeded())) {
    event.preventDefault();
  }
});

/** Returns false if a view in the container has to stay, and then points the person to it. */
export function canReplace(container) {
  if (!isHolding(container)) {
    return true;
  }
  if (held.querySelector('.notice').hidden) {
    showNotice(held, 'Wait for the answer of the server before you open something else.');
  }
  held.querySelector('[tabindex="-1"]').focus();
  return false;
}

/**
 * Shows a view in place of the current one, and tells screen readers by moving the focus.
 * Does nothing if the current one has to stay.
 */
export function show(container, view) {
  if (!canReplace(container)) {
    return;
  }
  container.replaceChildren(view);
  view.querySelector('[tabindex="-1"]').focus();
  placeChanged();
}

/**
 * Replaces the rows of a list. If the focus was on one of them, it moves to a heading, because
 * otherwise people who use a keyboard start again at the top of the page.
 */
export function replaceRows(list, rows, heading) {
  const hadFocus = list.contains(document.activeElement);
  list.replaceChildren(...rows);
  if (hadFocus) {
    heading.focus();
  }
}

export function showNotice(view, message) {
  const notice = view.querySelector('.notice');
  notice.textContent = message ?? '';
  notice.hidden = !message;
}

/**
 * Scrolls to the notice if there is one. Only for something that the person did further down the
 * page: when the page does something by itself, it must not move under their finger.
 */
export function revealNotice(view) {
  view.querySelector('.notice').scrollIntoView({ block: 'nearest' });
}

/** Takes messages by field name, and moves to the first field that has one. */
export function showFieldErrors(form, errors) {
  const inputs = [...form.querySelectorAll('input')];
  for (const input of inputs) {
    const message = errors[input.name];
    input.setAttribute('aria-invalid', Boolean(message));
    form.querySelector(`#${input.id}-error`).textContent = message ?? '';
  }
  inputs.find((input) => errors[input.name])?.focus();
}

/** Ignores more clicks on the button until the work is done. */
export async function whileBusy(button, work) {
  if (button.getAttribute('aria-disabled') === 'true') {
    return;
  }
  button.setAttribute('aria-disabled', 'true');
  try {
    await work();
  } finally {
    button.removeAttribute('aria-disabled');
  }
}
