"""Bounded localhost-only read workload. No login, uploads, saves, database writes or model calls."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import http.client
import json
import os
import platform
import threading
import time

BASE_PORT = 8080
ROUTES = ['/catalog', '/api/catalog', '/api/analytics', '/studio', '/api/evidence',
          '/assets/css/product.css', '/assets/images/motifs/minhe-pillow-flower.png']
DURATION_SECONDS = 5

def percentile(values, fraction):
    values = sorted(values)
    return round(values[min(len(values)-1, int((len(values)-1)*fraction))], 2)

def stage(concurrency):
    barrier = threading.Barrier(concurrency)
    def client(index):
        connection = http.client.HTTPConnection('127.0.0.1', BASE_PORT, timeout=12)
        samples, statuses, cookie = [], [], ''
        barrier.wait()
        deadline=time.perf_counter()+DURATION_SECONDS
        step=0
        while time.perf_counter()<deadline and step<10000:
            started = time.perf_counter()
            try:
                connection.request('GET', ROUTES[(step+index)%len(ROUTES)], headers={'Cookie': cookie})
                response = connection.getresponse()
                response.read()
                session = response.getheader('Set-Cookie')
                if session:
                    cookie = session.split(';', 1)[0]
                status = response.status
            except (OSError, http.client.HTTPException):
                status = 0
                connection.close()
                connection = http.client.HTTPConnection('127.0.0.1', BASE_PORT, timeout=12)
            samples.append((time.perf_counter()-started)*1000)
            statuses.append(status)
            step+=1
        connection.close()
        return samples, statuses
    started = time.perf_counter()
    with ThreadPoolExecutor(max_workers=concurrency) as executor:
        results = list(executor.map(client, range(concurrency)))
    elapsed = time.perf_counter()-started
    samples = [value for timings, _ in results for value in timings]
    statuses = [value for _, codes in results for value in codes]
    failures = sum(status != 200 for status in statuses)
    return {'concurrent_clients': concurrency, 'requests': len(samples), 'seconds': round(elapsed, 3),
            'requests_per_second': round(len(samples)/elapsed, 1), 'p50_ms': percentile(samples, .5),
            'p95_ms': percentile(samples, .95), 'p99_ms': percentile(samples, .99),
            'non_200': failures, 'status_counts': {str(code): statuses.count(code) for code in sorted(set(statuses))}}

if __name__ == '__main__':
    connection = http.client.HTTPConnection('127.0.0.1', BASE_PORT, timeout=25)
    for route in ROUTES:
        connection.request('GET', route)
        response = connection.getresponse()
        response.read()
        if response.status != 200:
            raise SystemExit('Warmup failed: '+route+' '+str(response.status))
    connection.close()
    results = []
    for level in (1, 10, 25, 50, 100):
        result = stage(level)
        results.append(result)
        print(json.dumps(result), flush=True)
        if result['non_200']/result['requests'] > .01 or result['p95_ms'] > 2500:
            break
    report = {'measuredAtUtc': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
              'environment': {'os': platform.platform(), 'logicalCpuCount': os.cpu_count(), 'heapMb': 512,
                              'httpMaxThreads': 64, 'apiConcurrentLimit': 48},
              'workload': {'host': '127.0.0.1', 'port': BASE_PORT, 'routes': ROUTES,
                           'secondsPerStage': DURATION_SECONDS, 'requestCapPerClient':10000, 'plainHttpKeepAlive': True,
                           'browserAssetCache': False, 'database': False, 'aiCalls': False},
              'limitations': 'Five-second localhost read-only stages; not a maximum-user guarantee, production SLA, long soak test or real database/AI capacity.',
              'results': results}
    destination = Path('.runtime/perf/readonly-sustained.json')
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
    print('Saved '+str(destination))
