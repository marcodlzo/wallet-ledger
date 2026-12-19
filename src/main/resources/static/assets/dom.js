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

/** Shows a view in place of the current one, and tells screen readers by moving the focus. */
export function show(container, view) {
  container.replaceChildren(view);
  view.querySelector('[tabindex="-1"]').focus();
}

export function showNotice(view, message) {
  const notice = view.querySelector('.notice');
  notice.textContent = message ?? '';
  notice.hidden = !message;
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
