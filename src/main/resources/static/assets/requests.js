import { render } from './dom.js';
import { showDay, showPesos } from './format.js';

/** Lists what others ask from this person, then what they asked for. Hidden while there is nothing. */
export function showRequests(section, { toYou, byYou }) {
  section.hidden = toYou.length + byYou.length === 0;
  section.querySelector('ul').replaceChildren(...toYou.map(toRowToYou), ...byYou.map(toRowByYou));
}

function toRowToYou({ person, amount, note, expiresAt }) {
  return render('request-to-you', {
    title: `${person} asks for ${showPesos(amount)}`,
    note: note ?? '',
    state: `Until ${showDay(expiresAt)}`,
  });
}

function toRowByYou({ person, amount, note, status, expiresAt }) {
  return render('request-by-you', {
    title: `You asked ${person} for ${showPesos(amount)}`,
    note: note ?? '',
    state: describeState(status, expiresAt),
  });
}

function describeState(status, expiresAt) {
  switch (status) {
    case 'PAID':
      return 'Paid';
    case 'DECLINED':
      return 'Declined';
    case 'EXPIRED':
      return 'Expired without an answer';
    default:
      return `Open until ${showDay(expiresAt)}`;
  }
}
