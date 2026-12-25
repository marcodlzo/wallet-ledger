import { getRecentRecipients } from './api.js';
import { render } from './dom.js';
import { showMobileNumber } from './format.js';

/**
 * Offers the last people that this person sent money to. A click fills in the number. Without any,
 * or without an answer, the form works as if there were no such list.
 *
 * @param form has the inputs "mobileNumber" and "amount", and a place for the list
 */
export async function offerRecentRecipients(form) {
  const { mobileNumber: numberInput, amount: amountInput } = form.elements;
  const numberAtStart = numberInput.value;
  const people = await getRecentRecipients().catch(() => []);
  // The list would push the amount away, and a tap meant for it could choose another person.
  if (numberInput.value !== numberAtStart) {
    return;
  }
  form.querySelector('.recent').append(...people.map(({ name, mobileNumber }) => {
    const number = showMobileNumber(mobileNumber);
    const button = render('recent-recipient', { name, mobileNumber: number });
    button.addEventListener('click', () => {
      // The form waits to send the same request again, so nothing in it may change.
      if (numberInput.readOnly) {
        return;
      }
      numberInput.value = number;
      amountInput.focus();
    });
    return button;
  }));
}
