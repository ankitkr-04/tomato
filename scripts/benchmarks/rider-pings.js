// Riders send their position through the real endpoint. Started by rider-pings.sh.
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';

const API = `${__ENV.BASE_URL}/api`;
const RIDERS = Number(__ENV.RIDERS);
const RATE = Number(__ENV.RATE);
const WARM_UP_SECONDS = 10;
const RUN_SECONDS = Number(__ENV.RUN_SECONDS);
const RUNS = ['run1', 'run2', 'run3'];
const STOP_SECONDS = 2;
// Without a gap, a run starts while the one before is still ending. k6 then wakes new users, who all
// read the list of riders first, and that delay would look like a slow server.
const GAP_SECONDS = STOP_SECONDS + 1;
const MAX_ACTORS_PER_CALL = 1000;
const JSON_BODY = { headers: { 'Content-Type': 'application/json' } };

// A fixed number of requests per second, whether or not the earlier ones were answered. With a fixed
// number of waiting users, a slow server would receive fewer requests and look better than it is.
function load(startSecond, seconds) {
    return {
        executor: 'constant-arrival-rate',
        startTime: `${startSecond}s`,
        duration: `${seconds}s`,
        rate: RATE,
        timeUnit: '1s',
        preAllocatedVUs: Math.min(200, Math.max(10, Math.ceil(RATE / 10))),
        maxVUs: 200,
        gracefulStop: `${STOP_SECONDS}s`,
    };
}

const scenarios = { warmUp: load(0, WARM_UP_SECONDS) };
// k6 reports a scenario on its own only if it has a threshold. The warm-up may not fail the test.
const thresholds = {
    'http_req_duration{scenario:warmUp}': ['max>=0'],
    'http_reqs{scenario:warmUp}': ['count>=0'],
    'checks{scenario:warmUp}': ['rate>=0'],
    'dropped_iterations{scenario:warmUp}': ['count>=0'],
};
RUNS.forEach((run, index) => {
    scenarios[run] = load(
        WARM_UP_SECONDS + GAP_SECONDS + index * (RUN_SECONDS + GAP_SECONDS),
        RUN_SECONDS,
    );
    thresholds[`http_req_duration{scenario:${run}}`] = ['p(95)<50'];
    thresholds[`http_reqs{scenario:${run}}`] = ['count>0'];
    thresholds[`checks{scenario:${run}}`] = ['rate==1'];
    thresholds[`dropped_iterations{scenario:${run}}`] = ['count==0'];
});

export const options = {
    scenarios,
    thresholds,
    summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
    const riders = [];
    while (riders.length < RIDERS) {
        const count = Math.min(MAX_ACTORS_PER_CALL, RIDERS - riders.length);
        const answer = http.post(`${API}/eval/actors`, JSON.stringify({ riders: count }), JSON_BODY);
        if (answer.status !== 200) {
            exec.test.abort(`no riders: ${answer.status}`);
        }
        riders.push(...answer.json('riders').map(({ id, token }) => ({ id, token })));
    }
    return riders;
}

export default function (riders) {
    // Each rider in turn, so that everyone pings equally often.
    const { id, token } = riders[exec.scenario.iterationInTest % riders.length];
    const position = {
        lat: 12.9716 + (Math.random() - 0.5) * 0.1,
        lng: 77.5946 + (Math.random() - 0.5) * 0.1,
        recorded_at: new Date().toISOString(),
    };
    const answer = http.post(`${API}/riders/${id}/location`, JSON.stringify(position), {
        headers: { ...JSON_BODY.headers, Authorization: `Bearer ${token}` },
        tags: { name: 'ping' },
    });
    // Two pings of one rider may overtake each other, so OUTDATED is a correct answer as well.
    check(answer, { answered: (r) => r.status === 200 && /STORED|OUTDATED/.test(r.body) });
}

export function handleSummary({ metrics }) {
    const lines = ['warmUp', ...RUNS].map((run) => {
        const seconds = run === 'warmUp' ? WARM_UP_SECONDS : RUN_SECONDS;
        const value = (metric, field) => metrics[`${metric}{scenario:${run}}`]?.values[field] ?? 0;
        const milliseconds = ['med', 'p(95)', 'p(99)', 'max']
            .map((field) => value('http_req_duration', field).toFixed(1).padStart(8))
            .join('');
        const perSecond = (value('http_reqs', 'count') / seconds).toFixed(0).padStart(8);
        const failed = `${value('checks', 'fails')}`.padStart(8);
        const notSent = `${value('dropped_iterations', 'count')}`.padStart(10);
        return `${run.padEnd(6)}${perSecond}${milliseconds}${failed}${notSent}`;
    });
    const head = 'run     sent/s  median     p95     p99     max  failed  not sent';
    return { stdout: `${head}\n${lines.join('\n')}\n` };
}
