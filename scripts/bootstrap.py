"""Download pinned runtime dependencies, then compile Java 17 sources. No Maven required."""
from pathlib import Path
import concurrent.futures
import os
import random
import subprocess
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / '.tools' / 'lib'
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}
POM = ET.parse(ROOT / 'pom.xml').getroot()
PROPERTIES = {node.tag.split('}')[-1]: node.text for node in POM.find('m:properties', NS)}
ARTIFACTS = []
MIRRORS = (
    'https://repo.maven.apache.org/maven2',
    'https://repo1.maven.org/maven2',
)
MAX_ATTEMPTS = max(1, int(os.environ.get('BOOTSTRAP_ATTEMPTS', '6')))
MAX_WORKERS = max(1, min(4, int(os.environ.get('BOOTSTRAP_WORKERS', '3'))))
for dependency in POM.findall('m:dependencies/m:dependency', NS):
    group = dependency.findtext('m:groupId', namespaces=NS).replace('.', '/')
    name = dependency.findtext('m:artifactId', namespaces=NS)
    version = dependency.findtext('m:version', namespaces=NS)
    for key, value in PROPERTIES.items():
        version = version.replace('${' + key + '}', value)
    ARTIFACTS.append((group, name, version))

def fetch_once(url, timeout=45):
    request = urllib.request.Request(url, headers={'User-Agent': 'qingxiu-bootstrap/1.1'})
    try:
        return urllib.request.urlopen(request, timeout=timeout)
    except urllib.error.HTTPError:
        # An HTTP error from the server is not a broken local proxy; let the retry loop
        # handle 429/5xx instead of immediately issuing a duplicate request.
        raise
    except OSError:
        # Some development shells inherit a stopped local proxy.
        return urllib.request.build_opener(urllib.request.ProxyHandler({})).open(request, timeout=timeout)


def retry_delay(error, attempt):
    retry_after = ''
    if isinstance(error, urllib.error.HTTPError):
        retry_after = error.headers.get('Retry-After', '') if error.headers else ''
    try:
        seconds = float(retry_after)
    except (TypeError, ValueError):
        seconds = 0
    if seconds <= 0:
        seconds = min(30, 2 ** attempt) + random.uniform(0, 0.75)
    return min(45, seconds)


def download(item):
    group, name, version = item
    filename = f'{name}-{version}.jar'
    target = LIB / filename
    if target.exists() and target.stat().st_size > 1000:
        return
    errors = []
    for attempt in range(1, MAX_ATTEMPTS + 1):
        mirror = MIRRORS[(attempt - 1) % len(MIRRORS)]
        url = f'{mirror}/{group}/{name}/{version}/{filename}'
        try:
            with fetch_once(url) as response:
                content = response.read()
            if len(content) <= 1000:
                raise ValueError(f'response too small ({len(content)} bytes)')
            temporary = target.with_suffix('.part')
            temporary.write_bytes(content)
            temporary.replace(target)
            print(f'Ready: {filename}' + (f' (attempt {attempt})' if attempt > 1 else ''), flush=True)
            return
        except urllib.error.HTTPError as error:
            errors.append(f'{mirror}: HTTP {error.code} {error.reason}')
            if error.code == 404:
                break
            if attempt < MAX_ATTEMPTS:
                delay = retry_delay(error, attempt)
                print(f'Retry {filename} after HTTP {error.code} in {delay:.1f}s (attempt {attempt}/{MAX_ATTEMPTS})', flush=True)
                time.sleep(delay)
        except (OSError, ValueError) as error:
            errors.append(f'{mirror}: {error}')
            if attempt < MAX_ATTEMPTS:
                delay = retry_delay(error, attempt)
                print(f'Retry {filename} after {error} in {delay:.1f}s (attempt {attempt}/{MAX_ATTEMPTS})', flush=True)
                time.sleep(delay)
    raise RuntimeError(f'Could not download {filename} after {MAX_ATTEMPTS} attempts: ' + '; '.join(errors))

if __name__ == '__main__':
    LIB.mkdir(parents=True, exist_ok=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=MAX_WORKERS) as pool:
        list(pool.map(download, ARTIFACTS))
    out = ROOT / 'target' / 'classes'
    out.mkdir(parents=True, exist_ok=True)
    sources = [str(p) for p in (ROOT / 'src/main/java').rglob('*.java')]
    subprocess.run(['javac', '--release', '17', '-encoding', 'UTF-8', '-cp', str(LIB / '*'), '-d', str(out), *sources], check=True)
    print('Java compilation passed.', flush=True)
