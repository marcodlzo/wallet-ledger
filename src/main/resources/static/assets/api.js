const TOKEN = 'wallet.accessToken';
const TIMEOUT_MS = 15_000;

/** The server understood the request and refused it. Nothing was changed. */
export class RefusedError extends Error {
  constructor(status, problem) {
    super(problem?.detail ?? `The server answered with status ${status}.`);
    this.status = status;
    this.title = problem?.title;
  }
}

/** No usable answer. The server may or may not have done what was asked. */
export class NoReplyError extends Error {}

// The token is gone when this tab closes. Other tabs and later visits must log in again.
export function isLoggedIn() {
  return sessionStorage.getItem(TOKEN) !== null;
}

export function logOut() {
  sessionStorage.removeItem(TOKEN);
}

async function request(method, path, body, headers = {}) {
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
  if (response.status >= 500) {
    throw new NoReplyError();
  }
  if (response.status === 401 && token) {
    logOut();
    window.dispatchEvent(new Event('login-expired'));
  }
  if (!response.ok) {
    throw new RefusedError(response.status, readProblem(text));
  }
  return JSON.parse(text);
}

function readProblem(text) {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

export async function logIn(mobileNumber, password) {
  const { accessToken } = await request('POST', '/login', { mobileNumber, password });
  sessionStorage.setItem(TOKEN, accessToken);
}

export function register(fullName, mobileNumber, password) {
  return request('POST', '/users', { fullName, mobileNumber, password });
}

export function getProfile() {
  return request('GET', '/me');
}

/** The first account is the one that receives payments sent to the mobile number. */
export async function getOrOpenAccount() {
  const [first] = await request('GET', '/accounts');
  return first ?? request('POST', '/accounts');
}

export function getAccount(id) {
  return request('GET', `/accounts/${id}`);
}

export function getEntries(accountId, page, size) {
  return request('GET', `/accounts/${accountId}/entries?page=${page}&size=${size}`);
}

export function lookUpRecipient(mobileNumber) {
  return request('POST', '/recipient-lookups', { mobileNumber });
}

export function transfer(fromAccountId, toAccountId, amount, idempotencyKey) {
  return request('POST', '/transfers', { fromAccountId, toAccountId, amount }, { 'Idempotency-Key': idempotencyKey });
}

export function cashIn(accountId, amount, idempotencyKey) {
  return request('POST', '/cash-ins', { accountId, amount }, { 'Idempotency-Key': idempotencyKey });
}
