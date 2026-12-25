import { NoReplyError } from './api.js';
import { hold, release, showNotice, whileBusy } from './dom.js';

/**
 * The last step before money moves. However many times the person presses the button, every
 * request has the same key, so the server acts on it once. The view stays on the page until the
 * result is known or the person closes it, because the key is lost with it.
 *
 * @param step.label what the confirm button says
 * @param step.check returns false if the request can't be sent yet, if that is possible
 * @param step.send sends the request, given the idempotency key
 * @param step.onDone called with the receipt
 * @param step.onBack called when the person goes back, after which a new key is used
 * @param step.onClose called when the person leaves without knowing the result
 * @param step.explain turns a refusal into a message
 */
export function confirmOnce(view, { label, check, send, onDone, onBack, onClose, explain }) {
  const idempotencyKey = newKey();
  const confirm = view.querySelector('[data-action="confirm"]');
  const back = view.querySelector('[data-action="back"]');
  const backLabel = back.textContent;
  let resultUnknown = false;

  confirm.textContent = label;
  // Going back allows a new request with a new key. That is only safe if this one failed.
  back.addEventListener('click', () => {
    release(view);
    if (resultUnknown) {
      onClose();
    } else {
      onBack();
    }
  });
  confirm.addEventListener('click', () => whileBusy(confirm, async () => {
    showNotice(view, null);
    if (check && !check()) {
      return;
    }
    back.disabled = true;
    hold(view);
    try {
      const receipt = await send(idempotencyKey);
      release(view);
      onDone(receipt);
    } catch (error) {
      // The server counts attempts before it looks at the key, so this says nothing about an earlier try.
      const mustWait = resultUnknown && error.status === 429;
      resultUnknown = mustWait || error instanceof NoReplyError;
      if (!resultUnknown) {
        release(view);
      }
      confirm.textContent = resultUnknown ? 'Try again' : label;
      back.textContent = resultUnknown ? 'Close' : backLabel;
      if (mustWait) {
        showNotice(view, `This may or may not have gone through. ${error.message} It will only go through once.`);
      } else if (resultUnknown) {
        showNotice(view, 'The server did not answer, so this may or may not have gone through. '
          + 'Try again to find out. It will only go through once.');
      } else {
        showNotice(view, explain(error));
      }
    } finally {
      back.disabled = false;
    }
  }));
}

// Not crypto.randomUUID, which is missing when a phone opens the page over plain http.
function newKey() {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
}
