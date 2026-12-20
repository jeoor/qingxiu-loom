"""Read-only session separation plus rejected/unknown writes; never calls a model or saves a work."""
import http.cookiejar
import json
import urllib.error
import urllib.request

def client():
    jar=http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPCookieProcessor(jar)),jar

def session(opener):
    with opener.open('http://127.0.0.1:8080/api/session',timeout=10) as response:
        assert response.headers.get('Cache-Control')=='no-store'
        return json.load(response)

a,jar_a=client();b,jar_b=client();sa=session(a);sb=session(b)
assert sa['csrfToken']!=sb['csrfToken']
assert session(a)['csrfToken']==sa['csrfToken']
assert session(b)['csrfToken']==sb['csrfToken']
assert next(cookie.value for cookie in jar_a if cookie.name=='JSESSIONID')!=next(cookie.value for cookie in jar_b if cookie.name=='JSESSIONID')
for token,expected in ((sa['csrfToken'],403),(sb['csrfToken'],404)):
    request=urllib.request.Request('http://127.0.0.1:8080/api/not-a-write-endpoint',data=b'{}',method='POST',headers={'Content-Type':'application/json','X-CSRF-Token':token})
    try:
        b.open(request,timeout=10)
        raise AssertionError('Unknown write unexpectedly succeeded')
    except urllib.error.HTTPError as error:
        assert error.code==expected,(error.code,expected)
for route in ('studio','works','account'):
    with a.open('http://127.0.0.1:8080/'+route,timeout=10) as response:
        assert response.headers.get('Cache-Control')=='private, no-store'
print('PASS: independent guest sessions/tokens, cross-session CSRF rejected, private pages not cached. This does not test future database ownership.')
