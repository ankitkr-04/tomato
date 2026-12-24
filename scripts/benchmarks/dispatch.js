// Customers order, restaurants cook and riders deliver, all through the real endpoints. Started by dispatch.sh.
import http from 'k6/http';
import exec from 'k6/execution';
import { check, sleep } from 'k6';
import { hmac } from 'k6/crypto';

const API = `${__ENV.BASE_URL}/api`;
const SECRET = __ENV.WEBHOOK_SECRET;
const RIDERS = 100;
const RIDER_CAPACITY = 2;
// They are online and keep looking, but never accept. Their offers run to the end.
const SILENT_RIDERS = 10;
const RESTAURANTS = 20;
const CUSTOMERS = 50;
const ORDERS = Number(__ENV.ORDERS);
const ORDER_SECONDS = Number(__ENV.ORDER_SECONDS);
// Orders in a place without riders, ready before the others and waiting all the time.
const ABANDONED = Number(__ENV.ABANDONED || 0);
const FINISH_SECONDS = Number(__ENV.FINISH_SECONDS || 75);

const CITY = { lat: Number(__ENV.LAT), lng: 77.5946 };
const EMPTY_PLACE = { lat: CITY.lat + 3, lng: CITY.lng };
const PING_EVERY_MS = 5000;
const UNTIL_PICKUP_MS = 5000;
const UNTIL_DELIVERY_MS = 10000;
const PARALLEL_CALLS = 20;
const TOTAL = 250;

export const options = {
    // k6 groups the calls of a batch per server and would send only 6 at a time.
    batchPerHost: PARALLEL_CALLS,
    batch: PARALLEL_CALLS,
    setupTimeout: '3m',
    scenarios: {
        orders: {
            executor: 'constant-arrival-rate',
            exec: 'order',
            rate: ORDERS,
            timeUnit: `${ORDER_SECONDS}s`,
            duration: `${ORDER_SECONDS}s`,
            preAllocatedVUs: 30,
        },
        riders: {
            executor: 'per-vu-iterations',
            exec: 'ride',
            vus: RIDERS,
            iterations: 1,
            maxDuration: `${ORDER_SECONDS + FINISH_SECONDS + 30}s`,
        },
    },
    thresholds: {
        checks: ['rate==1'],
        dropped_iterations: ['count==0'],
        'http_req_duration{name:ping}': ['p(95)<50'],
        'http_req_duration{name:offers}': ['p(95)<200'],
        'http_req_duration{name:accept}': ['p(95)<200'],
        'http_req_duration{name:ready}': ['p(95)<200'],
    },
    summaryTrendStats: ['count', 'med', 'p(95)', 'p(99)', 'max'],
};

function call(method, path, token, body, name) {
    const headers = { 'Content-Type': 'application/json' };
    if (token) {
        headers.Authorization = `Bearer ${token}`;
    }
    return { method, url: `${API}${path}`, body: body && JSON.stringify(body), params: { headers, tags: { name } } };
}

function send(request) {
    return http.request(request.method, request.url, request.body, request.params);
}

function createActors(body) {
    const answer = send(call('POST', '/eval/actors', null, body, 'setup'));
    if (answer.status !== 200) {
        exec.test.abort(`no actors: ${answer.status}`);
    }
    return answer.json();
}

function placeOrder(customer, restaurant, key) {
    const request = call('POST', '/orders', customer.token, { restaurant_id: restaurant.id, total: TOTAL }, 'place');
    request.params.headers['Idempotency-Key'] = key;
    return request;
}

function pay(orderId) {
    const request = call('POST', '/payments/webhook', null, {
        id: `evt_${orderId}`, type: 'payment.succeeded', data: { order_id: orderId, amount: TOTAL },
    }, 'pay');
    const time = Math.floor(Date.now() / 1000);
    request.params.headers['X-Signature'] = `t=${time},v1=${hmac('sha256', SECRET, `${time}.${request.body}`, 'hex')}`;
    return request;
}

function changeStatus(orderId, token, status, name) {
    return call('POST', `/orders/${orderId}/status`, token, { status }, name);
}

function abandonOrders() {
    const { restaurants, customers } = createActors({ restaurants: 1, customers: 1, near: EMPTY_PLACE });
    for (let sent = 0; sent < ABANDONED; sent += PARALLEL_CALLS) {
        const keys = Array.from({ length: Math.min(PARALLEL_CALLS, ABANDONED - sent) }, (_, i) => `abandoned-${sent + i}`);
        const ids = http.batch(keys.map((key) => placeOrder(customers[0], restaurants[0], key))).map((r) => r.json('id'));
        http.batch(ids.map(pay));
        const ready = http.batch(ids.map((id) => changeStatus(id, restaurants[0].token, 'READY', 'setup')));
        if (ready.some((answer) => answer.status !== 200)) {
            exec.test.abort('could not prepare the abandoned orders');
        }
    }
}

export function setup() {
    if (ABANDONED > 0) {
        abandonOrders();
    }
    const people = createActors({
        riders: RIDERS, rider_capacity: RIDER_CAPACITY, restaurants: RESTAURANTS, customers: CUSTOMERS, near: CITY,
    });
    return { ...people, end: Date.now() + (ORDER_SECONDS + FINISH_SECONDS) * 1000 };
}

export function order({ restaurants, customers }) {
    const number = exec.scenario.iterationInTest;
    const restaurant = restaurants[number % restaurants.length];
    const placed = send(placeOrder(customers[number % customers.length], restaurant, `order-${number}`));
    check(placed, { placed: (r) => r.status === 201 });
    const id = placed.json('id');
    check(send(pay(id)), { paid: (r) => r.status === 200 });
    check(send(changeStatus(id, restaurant.token, 'READY', 'ready')), { ready: (r) => r.status === 200 });
}

// One iteration is one rider for the whole test.
export function ride({ riders, end }) {
    const number = exec.scenario.iterationInTest;
    const { id, token } = riders[number];
    const silent = number < SILENT_RIDERS;
    const carried = [];
    let nextPing = 0;
    sleep(Math.random());
    while (Date.now() < end) {
        if (Date.now() >= nextPing) {
            const position = {
                lat: CITY.lat + (Math.random() - 0.5) * 0.03,
                lng: CITY.lng + (Math.random() - 0.5) * 0.03,
            };
            const pinged = send(call('POST', `/riders/${id}/location`, token, position, 'ping'));
            check(pinged, { pinged: (r) => r.status === 200 });
            nextPing = Date.now() + PING_EVERY_MS;
        }
        const list = send(call('GET', `/riders/${id}/offers`, token, null, 'offers'));
        check(list, { listed: (r) => r.status === 200 });
        if (!silent) {
            (list.json('offers') || []).forEach((offer) => carried.push(...accept(id, token, offer)));
        }
        deliver(token, carried);
        sleep(0.8 + Math.random() * 0.4);
    }
}

// Sent twice at the same moment, as a phone with a bad connection may do.
function accept(riderId, token, offer) {
    const request = call('POST', `/riders/${riderId}/offers/${offer.offer_id}/accept`, token, null, 'accept');
    const answers = http.batch([request, request]);
    check(answers, { 'accepted twice alike': (all) => all.every((r) => r.status === 200) });
    return [{ order: offer.order_id, status: 'PICKED_UP', at: Date.now() + UNTIL_PICKUP_MS }];
}

function deliver(token, carried) {
    for (let i = carried.length - 1; i >= 0; i--) {
        const job = carried[i];
        if (Date.now() < job.at) {
            continue;
        }
        const moved = send(changeStatus(job.order, token, job.status, 'deliver'));
        check(moved, { 'picked up or delivered': (r) => r.status === 200 });
        if (job.status === 'DELIVERED') {
            carried.splice(i, 1);
        } else {
            job.status = 'DELIVERED';
            job.at = Date.now() + UNTIL_DELIVERY_MS;
        }
    }
}

export function handleSummary({ metrics }) {
    const lines = ['ping', 'offers', 'accept', 'ready'].map((name) => {
        const values = metrics[`http_req_duration{name:${name}}`]?.values ?? {};
        const numbers = ['med', 'p(95)', 'p(99)', 'max'].map((field) => (values[field] ?? 0).toFixed(1).padStart(8)).join('');
        return `${name.padEnd(8)}${`${values.count ?? 0}`.padStart(7)}${numbers}`;
    });
    const failed = metrics.checks?.values.fails ?? 'unknown';
    const notSent = metrics.dropped_iterations?.values.count ?? 0;
    return {
        stdout: `request    sent  median     p95     p99     max  (milliseconds)\n${lines.join('\n')}\n`
            + `wrong answers: ${failed}, orders not sent: ${notSent}\n`,
    };
}
