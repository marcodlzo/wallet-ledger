// Amounts travel as decimal strings and are calculated as whole centavos in a BigInt.
// A JavaScript number is a floating-point value, so it never holds money here.

const MINUS = '−';

export function centavos(amount) {
  const [, sign, whole, fraction = ''] = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(amount);
  return BigInt(sign + whole + fraction.padEnd(2, '0'));
}

/** "-1234.5" becomes "−1,234.50". */
export function showAmount(amount) {
  const value = centavos(amount);
  const digits = (value < 0n ? -value : value).toString().padStart(3, '0');
  const whole = digits.slice(0, -2).replace(/\B(?=(\d{3})+$)/g, ',');
  return `${value < 0n ? MINUS : ''}${whole}.${digits.slice(-2)}`;
}

export function showPesos(amount) {
  return `₱${showAmount(amount)}`;
}

/** A change to the balance always shows its sign. */
export function showChange(amount) {
  return amount.startsWith('-') ? showAmount(amount) : `+${showAmount(amount)}`;
}

/**
 * Reads what a person typed. Returns null unless it is clearly a positive peso amount:
 * "1,500" is accepted, but "1,50" is not, because it could mean 1.50 or 150.
 */
export function parseAmount(text) {
  const typed = text.trim().replace(/^₱\s*/, '');
  if (!/^(\d+|\d{1,3}(,\d{3})+)(\.\d{1,2})?$/.test(typed)) {
    return null;
  }
  const amount = typed.replaceAll(',', '').replace(/^0+(?=\d)/, '');
  const tooLong = amount.split('.')[0].length > 13;
  return tooLong || centavos(amount) === 0n ? null : amount;
}

export const AMOUNT_ERROR = 'Enter an amount like 250 or 250.50.';

export const MOBILE_NUMBER_ERROR = 'Enter an 11-digit number that starts with 09.';

/** Accepts 0917 123 4567, 917-123-4567 and +63 917 123 4567. Returns +639171234567 or null. */
export function parseMobileNumber(text) {
  const match = /^(?:\+?63|0)?(9\d{9})$/.exec(text.replace(/[\s()-]/g, ''));
  return match && `+63${match[1]}`;
}

export function showMobileNumber(mobileNumber) {
  return mobileNumber.replace(/^\+63(\d{3})(\d{3})(\d{4})$/, '0$1 $2 $3');
}

/** Turns a browser's long self-description into, for example, "Chrome on Windows". */
export function showDevice(userAgent) {
  const find = (names) => names.find(([pattern]) => pattern.test(userAgent))?.[1];
  // Most browsers also claim to be Chrome or Safari, so the order matters.
  const browser = find([[/Edg/, 'Edge'], [/OPR\//, 'Opera'], [/SamsungBrowser/, 'Samsung Internet'],
    [/Firefox|FxiOS/, 'Firefox'], [/Chrome|CriOS/, 'Chrome'], [/Safari/, 'Safari']]);
  const system = find([[/Android/, 'Android'], [/iPhone/, 'iPhone'], [/iPad/, 'iPad'], [/Windows/, 'Windows'],
    [/Mac OS X/, 'Mac'], [/Linux/, 'Linux']]);
  return browser && system ? `${browser} on ${system}` : browser ?? system ?? 'Unknown device';
}

// The ledger is Philippine, so dates do not depend on where the phone is.
const timeZone = 'Asia/Manila';
const dayFormat = new Intl.DateTimeFormat('en-GB', { timeZone, day: '2-digit', month: 'short', year: 'numeric' });
const timeFormat = new Intl.DateTimeFormat('en-US', { timeZone, hour: 'numeric', minute: '2-digit' });

export function showDay(instant) {
  return dayFormat.format(new Date(instant));
}

export function showTime(instant) {
  return timeFormat.format(new Date(instant));
}

const isoDayFormat = new Intl.DateTimeFormat('en-US', { timeZone, day: '2-digit', month: '2-digit', year: 'numeric' });

/** The day in the Philippines, for example 2026-12-24. */
export function toIsoDay(instant) {
  const [month, day, year] = isoDayFormat.format(new Date(instant)).split('/');
  return `${year}-${month}-${day}`;
}

const monthFormat = new Intl.DateTimeFormat('en-GB', { timeZone, month: 'long', year: 'numeric' });
const yearMonthFormat = new Intl.DateTimeFormat('en-US', { timeZone, month: 'numeric', year: 'numeric' });

/** Every month from this one back to the month of the instant, for example { name: 'July 2026', value: '2026-07' }. */
export function monthsSince(instant) {
  const [firstMonth, firstYear] = yearMonthFormat.format(new Date(instant)).split('/').map(Number);
  let [month, year] = yearMonthFormat.format(new Date()).split('/').map(Number);
  const months = [];
  do {
    months.push({
      name: monthFormat.format(Date.UTC(year, month - 1, 15)),
      value: `${year}-${String(month).padStart(2, '0')}`,
    });
    [month, year] = month === 1 ? [12, year - 1] : [month - 1, year];
  } while (year > firstYear || (year === firstYear && month >= firstMonth));
  return months;
}
