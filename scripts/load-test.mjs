#!/usr/bin/env node
/** Closed-loop read-only load test. Usage:
 *   node scripts/load-test.mjs --base https://example.test --concurrency 50 --duration 5 --json out.json
 */
const args = process.argv.slice(2);
const arg = (name, fallback) => {
  const i = args.indexOf(name);
  return i >= 0 ? (args[i + 1] ?? fallback) : fallback;
};
const base = arg('--base', 'https://qxzz.kayro.cn').replace(/\/+$/, '');
const concurrency = Math.max(1, Number(arg('--concurrency', '10')));
const durationMs = Math.max(1000, Number(arg('--duration', '5')) * 1000);
const timeoutMs = Math.max(1000, Number(arg('--timeout', '10')) * 1000);
const jsonOut = arg('--json', '');
const paths = (arg('--paths', '') || '/,/,/,/catalog,/catalog,/api/catalog,/api/catalog,/assets/css/app.css').split(',');
const failures = new Map();
const statuses = new Map();
let nextPath = 0;
const durations = [];
let bytes = 0;

async function worker() {
  const end = Date.now() + durationMs;
  while (Date.now() < end) {
    const path = paths[nextPath++ % paths.length];
    const start = performance.now();
    try {
      const response = await fetch(base + path, {
        cache: 'no-store',
        redirect: 'manual',
        signal: AbortSignal.timeout(timeoutMs)
      });
      const body = await response.arrayBuffer();
      bytes += body.byteLength;
      const key = String(response.status);
      statuses.set(key, (statuses.get(key) || 0) + 1);
      if (!response.ok) failures.set('http ' + key, (failures.get('http ' + key) || 0) + 1);
    } catch (error) {
      const key = error?.name || 'fetch-failed';
      failures.set(key, (failures.get(key) || 0) + 1);
    } finally {
      durations.push(performance.now() - start);
    }
  }
}

const started = Date.now();
await Promise.all(Array.from({ length: concurrency }, worker));
const elapsed = (Date.now() - started) / 1000;
durations.sort((a, b) => a - b);
const percentile = (p) => durations[Math.min(durations.length - 1, Math.max(0, Math.ceil(durations.length * p) - 1))] ?? 0;
const result = {
  base,
  concurrency,
  durationSeconds: Number((elapsed).toFixed(2)),
  requests: durations.length,
  rps: Number((durations.length / elapsed).toFixed(1)),
  bytes,
  statuses: Object.fromEntries([...statuses.entries()].sort()),
  failures: Object.fromEntries([...failures.entries()].sort()),
  latencyMs: {
    p50: Number(percentile(0.50).toFixed(1)),
    p95: Number(percentile(0.95).toFixed(1)),
    p99: Number(percentile(0.99).toFixed(1)),
    max: Number((durations.at(-1) || 0).toFixed(1))
  }
};
console.log(JSON.stringify(result));
if (jsonOut) {
  const fs = await import('node:fs');
  fs.writeFileSync(jsonOut, JSON.stringify(result, null, 2) + '\n', 'utf8');
}
if (Object.keys(result.failures).length) process.exitCode = 1;
