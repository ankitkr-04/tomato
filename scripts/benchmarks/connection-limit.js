// Counts the answers by status and shows the slowest of each. Started by connection-limit.sh.
import http from 'k6/http';
import exec from 'k6/execution';
import { Trend } from 'k6/metrics';

const API = `${__ENV.BASE_URL}/api`;
const LONGER_THAN_ANY_LIMIT = '90s';
const STATUSES = [0, 200, 201, 409, 500, 503];
const answers = Object.fromEntries(STATUSES.map((status) => [status, new Trend(`status_${status}`)]));
const readers = Object.fromEntries(STATUSES.map((status) => [status, new Trend(`readers_${status}`)]));

const once = { executor: 'per-vu-iterations', iterations: 1, maxDuration: LONGER_THAN_ANY_LIMIT };
const SITUATIONS = {
    burst: {
        order: {
            executor: 'shared-iterations', exec: 'order', vus: Number(__ENV.CALLERS), iterations: Number(__ENV.ORDERS),
            maxDuration: LONGER_THAN_ANY_LIMIT,
        },
    },
    lock: {
        change: { ...once, exec: 'change', vus: 150 },
        read: { ...once, exec: 'read', vus: 5, startTime: '1s' },
    },
};

export const options = {
    scenarios: SITUATIONS[__ENV.SITUATION],
    summaryTrendStats: ['count', 'med', 'max'],
};

function headers(token, more) {
    return { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}`, ...more }, timeout: LONGER_THAN_ANY_LIMIT };
}

function count(trends, answer) {
    trends[answer.status].add(answer.timings.duration);
}

export function order() {
    const key = `${__ENV.RUN}-${exec.scenario.iterationInTest}`;
    const body = JSON.stringify({ restaurant_id: __ENV.RESTAURANT_ID });
    count(answers, http.post(`${API}/orders`, body, headers(__ENV.CUSTOMER, { 'Idempotency-Key': key })));
}

export function change() {
    const body = JSON.stringify({ status: 'CANCELLED' });
    count(answers, http.post(`${API}/orders/${__ENV.LOCKED_ORDER}/status`, body, headers(__ENV.RESTAURANT)));
}

export function read() {
    count(readers, http.get(`${API}/orders/${__ENV.OTHER_ORDER}`, headers(__ENV.CUSTOMER)));
}

export function handleSummary({ metrics }) {
    const lines = Object.entries(metrics)
        .filter(([name, metric]) => /^(status|readers)_/.test(name) && metric.values.count > 0)
        .map(([name, { values }]) => `${name.padEnd(12)}${`${values.count}`.padStart(6)} times, median ${(values.med / 1000).toFixed(2)} s, longest ${(values.max / 1000).toFixed(2)} s`);
    return { stdout: `${lines.sort().join('\n')}\n` };
}
