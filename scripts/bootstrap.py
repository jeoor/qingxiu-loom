"""Download pinned runtime dependencies, then compile Java 17 sources. No Maven required."""
from pathlib import Path
import concurrent.futures
import subprocess
import urllib.request
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / '.tools' / 'lib'
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}
POM = ET.parse(ROOT / 'pom.xml').getroot()
PROPERTIES = {node.tag.split('}')[-1]: node.text for node in POM.find('m:properties', NS)}
ARTIFACTS = []
for dependency in POM.findall('m:dependencies/m:dependency', NS):
    group = dependency.findtext('m:groupId', namespaces=NS).replace('.', '/')
    name = dependency.findtext('m:artifactId', namespaces=NS)
    version = dependency.findtext('m:version', namespaces=NS)
    for key, value in PROPERTIES.items():
        version = version.replace('${' + key + '}', value)
    ARTIFACTS.append((group, name, version))

def download(item):
    group, name, version = item
    filename = f'{name}-{version}.jar'
    target = LIB / filename
    if target.exists() and target.stat().st_size > 1000:
        return
    url = f'https://repo.maven.apache.org/maven2/{group}/{name}/{version}/{filename}'
    try:
        response = urllib.request.urlopen(url, timeout=45)
    except OSError:
        # Some development shells inherit a stopped local proxy.
        response = urllib.request.build_opener(urllib.request.ProxyHandler({})).open(url, timeout=45)
    with response:
        content = response.read()
    temporary = target.with_suffix('.part')
    temporary.write_bytes(content)
    temporary.replace(target)
    print(f'Ready: {filename}', flush=True)

if __name__ == '__main__':
    LIB.mkdir(parents=True, exist_ok=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
        list(pool.map(download, ARTIFACTS))
    out = ROOT / 'target' / 'classes'
    out.mkdir(parents=True, exist_ok=True)
    sources = [str(p) for p in (ROOT / 'src/main/java').rglob('*.java')]
    subprocess.run(['javac', '--release', '17', '-encoding', 'UTF-8', '-cp', str(LIB / '*'), '-d', str(out), *sources], check=True)
    print('Java compilation passed.', flush=True)
