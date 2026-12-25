"""Read-only handoff checks. Python standard library only; never installs packages."""
from pathlib import Path
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
from css_syntax import check_file as css_check_file

errors = []
docs = [ROOT / name for name in ('AGENTS.md', 'TASKS.md', 'README.md')]
docs += list((ROOT / 'docs').glob('*.md'))
for path in docs:
    if not path.exists():
        errors.append(f'Missing entry: {path.relative_to(ROOT)}')
        continue
    for target in re.findall(r'\]\(([^)]+)\)', path.read_text(encoding='utf-8-sig')):
        if '://' in target or target.startswith('#'):
            continue
        target = target.strip('<>').split('#')[0]
        if target and not (path.parent / target).exists():
            errors.append(f'Broken link: {path.relative_to(ROOT)} -> {target}')
if (ROOT / 'AGENT.md').exists():
    errors.append('AGENT.md was explicitly removed by the user; use AGENTS.md.')
for path in (ROOT / 'src/main/webapp/assets/data').glob('*.json'):
    try:
        json.loads(path.read_text(encoding='utf-8-sig'))
    except (ValueError, OSError) as error:
        errors.append(f'Invalid JSON {path.name}: {error}')
try:
    data_root = ROOT / 'src/main/webapp/assets/data'
    media = json.loads((data_root / 'media-manifest.json').read_text(encoding='utf-8'))['assets']
    catalog = json.loads((data_root / 'patterns.json').read_text(encoding='utf-8'))
    evidence = json.loads((data_root / 'pattern-evidence.json').read_text(encoding='utf-8'))
    eligible = {item['id'] for item in media if item.get('editable') is True
                and item.get('displayAllowed') is True and item.get('sourceType') == 'REAL'
                and item.get('verificationStatus') == 'VERIFIED' and item.get('rightsStatus') == 'CLEARED'
                and item.get('originEvidence', {}).get('sourceId')
                and item.get('originEvidence', {}).get('referenceImageId')}
    for item in catalog:
        if item.get('asset') not in eligible:
            errors.append(f'Active catalog contains unverified artwork: {item.get("id")}')
    source_ids = {source['id'] for source in evidence['sources']}
    for item in evidence['records']:
        if not item.get('sourceIds') or not set(item['sourceIds']) <= source_ids:
            errors.append(f'Evidence record lacks a registered source: {item.get("id")}')
except (ValueError, KeyError, OSError, TypeError) as error:
    errors.append(f'Invalid provenance registry: {error}')
for path in (ROOT / 'src/main/webapp/assets/js').rglob('*.js'):
    result = subprocess.run(['node', '--check', str(path)], capture_output=True, text=True, encoding='utf-8', errors='replace')
    if result.returncode:
        errors.append(f'JS syntax {path.name}: {result.stderr.strip()}')
for path in (ROOT / 'src/main/webapp/assets/css').rglob('*.css'):
    for line, message in css_check_file(path):
        errors.append(f'CSS syntax {path.relative_to(ROOT)}:{line}: {message}')

# Guard against the most common stale-page cause: a JSP or ES module pointing at a missing asset.
webapp = ROOT / 'src/main/webapp'
views = list((webapp / 'WEB-INF/views').rglob('*.jsp'))
for path in views:
    text = path.read_text(encoding='utf-8-sig', errors='ignore')
    for ref in re.findall(r'\$\{base\}([^\"\'\s<>]+?\.(?:css|js))(?:\?[^\"\'\s<>]*)?', text):
        if not (webapp / ref).exists():
            errors.append(f'Missing web asset: {path.relative_to(ROOT)} -> {ref}')
for path in (webapp / 'assets/js').rglob('*.js'):
    text = path.read_text(encoding='utf-8-sig', errors='ignore')
    for ref in re.findall(r"(?:from\s+|import\s*\()\s*['\"](\.[^'\"]+\.js)(?:\?[^'\"]*)?['\"]", text):
        target = (path.parent / ref).resolve()
        if not target.exists():
            errors.append(f'Missing ES module: {path.relative_to(ROOT)} -> {ref}')
try:
    ET.parse(ROOT / 'pom.xml')
    ET.parse(ROOT / 'src/main/webapp/WEB-INF/web.xml')
except ET.ParseError as error:
    errors.append(f'Invalid project XML: {error}')
def nonblank_lines(paths):
    return sum(1 for path in paths for line in path.read_text(encoding='utf-8-sig', errors='ignore').splitlines() if line.strip())

server = nonblank_lines(list((ROOT / 'src/main/java').rglob('*.java')) + list((ROOT / 'src/main/webapp/WEB-INF/views').rglob('*.jsp')))
front_js = nonblank_lines(list((ROOT / 'src/main/webapp/assets/js').rglob('*.js')))
front_css = nonblank_lines(list((ROOT / 'src/main/webapp/assets/css').rglob('*.css')))
share_js = server / (server + front_js) * 100 if server + front_js else 0
share_all = server / (server + front_js + front_css) * 100 if server + front_js + front_css else 0
if share_js < 55:
    errors.append(f'Java/JSP share vs JS below 55%: {share_js:.2f}%')
if share_all < 50:
    errors.append(f'Java/JSP share including CSS below 50%: {share_all:.2f}%')

if errors:
    print('\n'.join(errors))
    sys.exit(1)
print(f'PASS: {len(docs)} documents, local links, JSON/XML and own JavaScript syntax.')
print(f'Java/JSP {server} lines; JS {front_js}; CSS {front_css}; server/JS {share_js:.2f}%, server/all {share_all:.2f}%.')
print('This does not verify rendered UI, model calls, authentication or database transactions.')
