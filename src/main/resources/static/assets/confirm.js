import { NoReplyError } from './api.js';
import { hold, release, showNotice, whileBusy } from './dom.js';

const NO_ANSWER = 'The server did not answer, so this may or may not have gone through. '
  + 'Try again to find out. It will only go through once.';

/**
 * The last step before money moves. However many times the person presses the button, every
 * request has the same key, so the server acts on it once. The view stays on the page until the
 * result is known or the person closes it, so that they hear about it.
 *
 * @param step.label what the confirm button says
 * @param step.check returns false if the request can't be sent yet, if that is possible
 * @param step.send sends the request, given the idempotency key
 * @param step.forget called with the idempotency key once the result is known
 * @param step.unansweredKey the key of a request that was sent before without an answer, if it was
 * @param step.leaveLabel what the button to leave without knowing the result says
 * @param step.onDone called with the receipt
 * @param step.onBack called when the person goes back, after which a new key is used
 * @param step.onClose called when the person leaves without knowing the result
 * @param step.explain turns a refusal into a message
 */
export function confirmOnce(view, {
  label, check, send, forget = () => {}, unansweredKey, leaveLabel = 'Close', onDone, onBack, onClose, explain,
}) {
  const idempotencyKey = unansweredKey ?? newKey();
  const confirm = view.querySelector('[data-action="confirm"]');
  const back = view.querySelector('[data-action="back"]');
  const backLabel = back.textContent;
  let resultUnknown;

  function setResultUnknown(unknown) {
    resultUnknown = unknown;
    confirm.textContent = unknown ? 'Try again' : label;
    back.textContent = unknown ? leaveLabel : backLabel;
  }

  setResultUnknown(Boolean(unansweredKey));
  if (resultUnknown) {
    hold(view);
    showNotice(view, NO_ANSWER);
  }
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
      forget(idempotencyKey);
      release(view);
      onDone(receipt);
    } catch (error) {
      // The server checks the login and counts attempts before it looks at the key, so these say
      // nothing about an earlier try.
      const isStillUnknown = resultUnknown && [401, 429].includes(error.status);
      setResultUnknown(isStillUnknown || error instanceof NoReplyError);
      if (!resultUnknown) {
        release(view);
        forget(idempotencyKey);
      }
      if (isStillUnknown) {
        showNotice(view, `This may or may not have gone through. ${error.message} It will only go through once.`);
      } else if (resultUnknown) {
        showNotice(view, NO_ANSWER);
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
