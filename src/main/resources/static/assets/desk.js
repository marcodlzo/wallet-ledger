import { placeChanged } from './back.js';
import { canReplace, isHolding, show } from './dom.js';

/**
 * The part of the wallet and of the counter where one thing at a time is open, such as a form, a
 * question or a receipt. A form that the person has not sent yet waits while they look at
 * something else. Those forms have "data-keep" in index.html. Once a payment is made its receipt
 * takes the place of the form, so the form can't come back.
 *
 * @param isAtRest returns whether this view is there when nothing is open
 * @param showRest shows what is there when nothing is open
 */
export function deskOf(slot, { isAtRest, showRest }) {
  let kept = null;
  let findNextFocus = () => null;

  const depthOf = (view) => (isAtRest(view) && !isHolding(slot) ? 0 : 1);

  return {
    /**
     * @param start shows the first step in the slot
     * @param nextFocus returns what gets the focus afterwards, if it is still on the page
     */
    open(start, nextFocus = () => null) {
      if (!canReplace(slot)) {
        return;
      }
      const current = slot.firstElementChild;
      if (current.matches('[data-keep]')) {
        kept = current;
      }
      findNextFocus = nextFocus;
      start();
    },

    close() {
      if (kept) {
        const form = kept;
        kept = null;
        show(slot, form);
      } else {
        showRest();
      }
      findNextFocus()?.focus();
      findNextFocus = () => null;
      placeChanged();
    },

    /** Returns false if the step that is open has none before it. Those that do have a "data-previous" button. */
    returnToPreviousStep() {
      const button = slot.querySelector('[data-previous]');
      button?.click();
      return Boolean(button);
    },

    /** See definePlace. */
    depth: () => (kept ? depthOf(kept) + 1 : depthOf(slot.firstElementChild)),

    isKeepingForm: () => kept !== null,

    dropForm() {
      kept = null;
    },
  };
}
