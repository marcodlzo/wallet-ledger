import { getStatement } from './api.js';
import { onAction, render, show, showNotice } from './dom.js';
import { onSubmit } from './form.js';
import { monthsSince } from './format.js';

/** Lets the person pick a month and download its entries. */
export function startStatement(slot, account, { onClose }) {
  const view = render('statement-form');
  const months = view.querySelector('select');
  months.append(...monthsSince(account.createdAt).map(({ name, value }) => new Option(name, value)));
  onAction(view, 'close', onClose);
  onSubmit(view, {
    check: () => ({}),
    send: async ({ month }) => save(await getStatement(account.id, month), `wallet-statement-${month}.csv`),
    onRefused: (error) => showNotice(view, error.message),
  });
  show(slot, view);
}

// A plain link can't download this, because the request needs the token in a header.
function save(file, name) {
  const link = document.createElement('a');
  link.href = URL.createObjectURL(file);
  link.download = name;
  link.click();
  // Not at once: some browsers read the file only after the click.
  setTimeout(() => URL.revokeObjectURL(link.href), 60_000);
}
