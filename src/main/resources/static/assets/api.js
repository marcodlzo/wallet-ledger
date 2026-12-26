const TOKEN = 'wallet.accessToken';
const DEVICE_TOKENS = 'wallet.deviceTokens';
const MAX_DEVICE_TOKENS = 5;
const TIMEOUT_MS = 15_000;

/** The server understood the request and refused it. Nothing was changed. */
export class RefusedError extends Error {
  constructor(status, problem, retryAfterSeconds) {
    super(status === 429
      ? `Too many attempts. Try again in ${showWait(retryAfterSeconds)}.`
      : problem?.detail ?? `The server answered with status ${status}.`);
    this.status = status;
    this.title = problem?.title;
  }
}

function showWait(seconds) {
  const minutes = Math.ceil(seconds / 60);
  if (minutes > 90) {
    return `${Math.ceil(minutes / 60)} hours`;
  }
  return minutes === 1 ? '1 minute' : `${minutes} minutes`;
}

/** No usable answer. The server may or may not have done what was asked. */
export class NoReplyError extends Error {}

// The token is gone when this tab closes. Other tabs and later visits must log in again.
export function isLoggedIn() {
  return sessionStorage.getItem(TOKEN) !== null;
}

function forgetToken() {
  sessionStorage.removeItem(TOKEN);
}

/** Does not wait for the server. If it can't be reached, the token still expires by itself. */
export function logOut() {
  request('POST', '/logout').catch(() => {});
  forgetToken();
}

async function request(...details) {
  const text = await send(...details);
  return text ? readJson(text) : null;
}

/** The server only writes JSON. Anything else comes from a proxy or a login page of the network. */
function readJson(text) {
  try {
    return JSON.parse(text);
  } catch {
    throw new NoReplyError();
  }
}

async function send(method, path, body, headers = {}) {
  const token = sessionStorage.getItem(TOKEN);
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }
  if (body) {
    headers['Content-Type'] = 'application/json';
  }
  let response;
  let text;
  try {
    const signal = AbortSignal.timeout(TIMEOUT_MS);
    response = await fetch(`/api${path}`, { method, headers, body: body && JSON.stringify(body), signal });
    text = await response.text();
  } catch {
    throw new NoReplyError();
  }
  const isCutOff = response.ok && !text && response.status !== 204;
  if (response.status >= 500 || isCutOff) {
    throw new NoReplyError();
  }
  const problem = response.ok || !text ? null : readJson(text);
  if (response.status === 401 && token && token === sessionStorage.getItem(TOKEN)) {
    forgetToken();
    window.dispatchEvent(new Event('login-expired'));
  }
  if (!response.ok) {
    throw new RefusedError(response.status, problem, Number(response.headers.get('Retry-After')));
  }
  return text;
}

export async function logIn(mobileNumber, password) {
  const details = { mobileNumber, password, deviceTokens: getDeviceTokens() };
  const { accessToken, deviceToken } = await request('POST', '/login', details);
  sessionStorage.setItem(TOKEN, accessToken);
  rememberDevice(deviceToken);
}

/**
 * They show the server that people logged in on this device before, so strangers can't lock them
 * out of it. They stay after a logout, but nobody can log in with them. Nothing here says whose
 * they are, because the next person at a shared computer could read that.
 */
function getDeviceTokens() {
  return localStorage.getItem(DEVICE_TOKENS)?.split(' ') ?? [];
}

/** Forgets the person who has not logged in here for the longest time if there are too many. */
function rememberDevice(token) {
  const others = getDeviceTokens().filter((other) => other !== token);
  localStorage.setItem(DEVICE_TOKENS, [token, ...others].slice(0, MAX_DEVICE_TOKENS).join(' '));
}

export function register(fullName, mobileNumber, password) {
  return request('POST', '/users', { fullName, mobileNumber, password });
}

export function getProfile() {
  return request('GET', '/me');
}

export function changePassword(currentPassword, newPassword) {
  return request('POST', '/me/password', { currentPassword, newPassword });
}

export function getSessions() {
  return request('GET', '/sessions');
}

/** The last logins and wrong passwords, newest first. */
export function getLoginActivity() {
  return request('GET', '/login-activity');
}

export function closeSession(id) {
  return request('DELETE', `/sessions/${id}`);
}

/** The first account is the one that receives payments sent to the mobile number. */
export async function getOrOpenAccount() {
  const [first] = await request('GET', '/accounts');
  return first ?? request('POST', '/accounts');
}

export function getAccount(id) {
  return request('GET', `/accounts/${id}`);
}

/**
 * @param direction IN, OUT or BOTH
 * @param before the transaction after which the list continues, or nothing for the newest entries
 */
export function getEntries(accountId, direction, before) {
  const query = new URLSearchParams({ direction, ...(before && { before }) });
  return request('GET', `/accounts/${accountId}/entries?${query}`);
}

/** @param month for example 2026-12 */
export async function getStatement(accountId, month) {
  const text = await send('GET', `/accounts/${accountId}/statement?month=${month}`);
  // Every statement starts with this heading, even an empty one. Anything else is not from the server.
  if (!text.startsWith('Date,')) {
    throw new NoReplyError();
  }
  // Reading the text drops the byte order mark, which Excel needs to show names and notes correctly.
  return new Blob(['\uFEFF', text], { type: 'text/csv' });
}

export function lookUpRecipient(mobileNumber) {
  return request('POST', '/recipient-lookups', { mobileNumber });
}

export function reverseCashIn(transactionId, idempotencyKey) {
  return request('POST', `/cash-ins/${transactionId}/reversal`, null, { 'Idempotency-Key': idempotencyKey });
}

export function createCashOutCode(accountId, amount) {
  return request('POST', '/cash-out-codes', { accountId, amount });
}

/** The code that still works, without its digits, or null if there is none. */
export function getOpenCashOutCode() {
  return request('GET', '/cash-out-codes');
}

/** @returns OPEN, USED or EXPIRED */
export async function getCashOutCodeStatus(id) {
  return (await request('GET', `/cash-out-codes/${id}`)).status;
}

export function cancelCashOutCode() {
  return request('DELETE', '/cash-out-codes');
}

export function payOut(details, idempotencyKey) {
  return request('POST', '/cash-outs', details, { 'Idempotency-Key': idempotencyKey });
}

/** How much this person may send per day, and how much of that is left today. */
export function getTransferLimit() {
  return request('GET', '/transfer-limit');
}

export function getRecentRecipients() {
  return request('GET', '/recent-recipients');
}

export function transfer(details, idempotencyKey) {
  return request('POST', '/transfers', details, { 'Idempotency-Key': idempotencyKey });
}

/** Requests for money: the open ones to this person, and what happened to the ones by them. */
export function getMoneyRequests() {
  return request('GET', '/money-requests');
}

export function askForMoney(details, idempotencyKey) {
  return request('POST', '/money-requests', details, { 'Idempotency-Key': idempotencyKey });
}

export function payMoneyRequest(id, fromAccountId, idempotencyKey) {
  return request('POST', `/money-requests/${id}/payment`, { fromAccountId }, { 'Idempotency-Key': idempotencyKey });
}

export function declineMoneyRequest(id) {
  return request('POST', `/money-requests/${id}/decline`);
}

/** Blocks the person who made this request, and declines all their open ones. */
export function blockRequester(requestId) {
  return request('POST', `/money-requests/${requestId}/block`);
}

/** The people who can't ask this person for money, with the last one first. */
export function getBlockedPeople() {
  return request('GET', '/blocked-people');
}

/** @param id the one from the list of blocked people */
export function unblock(id) {
  return request('DELETE', `/blocked-people/${id}`);
}

export function cancelMoneyRequest(id) {
  return request('DELETE', `/money-requests/${id}`);
}

/**
 * The cash-ins and cash-outs of this agent.
 *
 * @param before the transaction after which the list continues, or nothing for the newest entries
 */
export function getCounterEntries(before) {
  return request('GET', `/counter/entries${before ? `?before=${before}` : ''}`);
}

/**
 * How much cash this agent received and paid out on one day.
 *
 * @param date for example 2026-12-24, or nothing for today, whatever day that is for the server
 */
export function getCounterTotals(date) {
  return request('GET', date ? `/counter/days/${date}` : '/counter/today');
}

export function cashIn(details, idempotencyKey) {
  return request('POST', '/cash-ins', details, { 'Idempotency-Key': idempotencyKey });
}
