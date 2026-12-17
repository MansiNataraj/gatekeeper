// Load test for the gateway. Creates a few API keys through the admin API, spreads requests over them,
// and counts allowed (200) and blocked (429) responses.
//
//   k6 run -e BASE_URL=http://localhost:8080 -e ROUTE=/api/bench/token-bucket -e RATE=500 -e DURATION=30s \
//          loadtest/k6-gatekeeper.js
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const ROUTE = __ENV.ROUTE || '/api/bench/token-bucket';
const RATE = Number(__ENV.RATE || 500);
const DURATION = __ENV.DURATION || '30s';
const KEYS = Number(__ENV.KEYS || 10);
const ADMIN_USER = __ENV.ADMIN_USER || 'admin';
const ADMIN_PASSWORD = __ENV.ADMIN_PASSWORD || 'admin';

// 429 is an expected answer from a rate limiter, not a failure. Anything else that is not 200 is.
http.setResponseCallback(http.expectedStatuses(200, 429));

const allowed = new Counter('gk_allowed');
const blocked = new Counter('gk_blocked');

export const options = {
  scenarios: {
    load: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: Math.max(50, Math.ceil(RATE / 5)),
      maxVUs: Math.max(200, RATE),
    },
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

function adminHeaders(token) {
  return { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` } };
}

export function setup() {
  const login = http.post(
    `${BASE_URL}/admin/login`,
    JSON.stringify({ username: ADMIN_USER, password: ADMIN_PASSWORD }),
    { headers: { 'Content-Type': 'application/json' } },
  );
  if (login.status !== 200) {
    throw new Error(`admin login failed with ${login.status}: check ADMIN_USER / ADMIN_PASSWORD`);
  }
  const token = login.json('token');

  const run = Date.now();
  const keys = [];
  for (let i = 0; i < KEYS; i++) {
    const res = http.post(
      `${BASE_URL}/admin/keys`,
      JSON.stringify({ name: `k6-${run}-${i}`, userId: `k6-user-${i}` }),
      adminHeaders(token),
    );
    if (res.status !== 201) {
      throw new Error(`could not create key ${i}: ${res.status}`);
    }
    keys.push({ id: res.json('info.id'), key: res.json('key') });
  }
  return { token, keys };
}

export default function (data) {
  const key = data.keys[__ITER % data.keys.length].key;
  const res = http.get(`${BASE_URL}${ROUTE}/ping`, { headers: { 'X-API-Key': key } });
  const ok = res.status === 200;
  if (ok) {
    allowed.add(1);
  } else if (res.status === 429) {
    blocked.add(1);
  }
  check(res, { 'status is 200 or 429': (r) => r.status === 200 || r.status === 429 });
}

export function teardown(data) {
  for (const k of data.keys) {
    http.del(`${BASE_URL}/admin/keys/${k.id}`, null, adminHeaders(data.token));
  }
}
