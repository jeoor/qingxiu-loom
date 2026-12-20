"""Read-only checks of rendered JSP, escaping, view protection and shared registry APIs."""
import json
import urllib.error
import urllib.parse
import urllib.request

base = 'http://127.0.0.1:8080/'
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

def get(path):
    try:
        with opener.open(base + path, timeout=25) as response:
            return response.status, response.read().decode('utf-8')
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode('utf-8')

pages = {'': '一针一线', 'catalog': '纹样图鉴', 'patterns/panxiu-plum': '五瓣梅',
         'studio': 'canvas-size', 'works': '我的灵感档案', 'insights': '资料构成',
         'assistant': '新对话', 'account': '我的创作空间'}
for path, expected in pages.items():
    status, html = get(path)
    assert status == 200 and expected in html, (path, status)
    assert '青绣知作' in html and 'site-header' in html and 'site-footer' in html
    assert '<%@' not in html and '<c:forEach' not in html, 'JSP source was not rendered'

payload = '<img src=x onerror=alert(1)>'
status, html = get('catalog?' + urllib.parse.urlencode({'q': payload, 'type': 'documents'}))
assert status == 200 and payload not in html and '&lt;img' in html, 'Search output must be escaped'
assert get('WEB-INF/views/pages/catalog.jsp')[0] == 404
assert get('patterns/not-a-real-record')[0] == 404
assert get('catalog?type=unknown')[0] == 400
assert get('api/evidence?' + urllib.parse.urlencode({'q': 'x' * 101}))[0] == 400
status, body = get('api/evidence?' + urllib.parse.urlencode({'q': '五瓣梅'}))
data = json.loads(body)
assert status == 200 and any(item['id'] == 'panxiu-plum' for item in data['items'])
status, body = get('api/analytics')
statistics = json.loads(body)
status, body = get('api/catalog')
catalog = json.loads(body)
assert statistics['assetCount'] == len(catalog['items'])
assert statistics['documentCount'] == catalog['documentCount']
print('PASS: 8 server-rendered JSP pages, escaped search, protected views, errors, evidence and shared counts.')
