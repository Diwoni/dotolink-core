#!/usr/bin/env python3
"""Fixed-latency fake provider server for local load tests.

Imitates, on one loopback port, the four outbound providers of the extraction pipeline:
  * Instagram public post page   GET  /p/<code>/  (/reel/<code>/)
  * Apify actor run              POST /v2/acts/<actor>/runs, GET /v2/actor-runs/<id>,
                                 GET  /v2/datasets/<id>/items, DELETE ...
  * Gemini generateContent       POST /v1beta/models/<model>:generateContent
  * Naver Local / Geocode / Tavily  GET /search/v1/local, GET /map-geocode/v2/geocode, POST /extract

Latency and ratios come from a JSON config file (see config.json) and are re-read on
POST /__perf/reset. Every provider call is appended to <out>/calls.jsonl with its start/end
time, and /__perf/stats returns counts plus the maximum number of concurrent calls per provider.
It never makes an outbound connection and accepts no real credential.
"""
import argparse
import hashlib
import html
import json
import os
import re
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOCK = threading.Lock()
STATE = {}
CONFIG = {}
CONFIG_PATH = None
OUT_DIR = None
LOG_FILE = None


def now():
    return time.time()


def load_config():
    global CONFIG
    with open(CONFIG_PATH, encoding='utf-8') as f:
        CONFIG = json.load(f)


def reset_state():
    global LOG_FILE
    with LOCK:
        STATE.clear()
        STATE.update({'active': {}, 'max': {}, 'counts': {}, 'runs': {}, 'started': now()})
        if LOG_FILE:
            LOG_FILE.close()
        os.makedirs(OUT_DIR, exist_ok=True)
        LOG_FILE = open(os.path.join(OUT_DIR, 'calls.jsonl'), 'w', encoding='utf-8')


def enter(provider, op):
    with LOCK:
        a = STATE['active'].get(provider, 0) + 1
        STATE['active'][provider] = a
        STATE['max'][provider] = max(STATE['max'].get(provider, 0), a)
        key = provider + '.' + op
        STATE['counts'][key] = STATE['counts'].get(key, 0) + 1
        return a


def leave(provider, op, start, status, concurrent, extra=None):
    end = now()
    with LOCK:
        STATE['active'][provider] -= 1
        row = {'provider': provider, 'op': op, 'start': start, 'end': end, 'status': status,
               'concurrentAtStart': concurrent}
        if extra:
            row.update(extra)
        LOG_FILE.write(json.dumps(row, ensure_ascii=False) + '\n')
        LOG_FILE.flush()


# Bench inputs: pf<tag6><index4><places 1-9><D|A>, e.g. pf1a2b3c00422A.
MARKED = re.compile(r'^p[fw][0-9a-z]{6}[0-9]{4}([1-9])([DA])$')


def ratio_hit(code, ratio, salt):
    """Deterministic per post. Bench inputs carry an explicit D(irect)/A(pify) marker so every
    condition and repetition sees the same fallback positions; other codes use a stable hash."""
    marked = MARKED.match(code)
    if marked:
        return marked.group(2) == 'A'
    h = hashlib.sha256((salt + ':' + code).encode()).digest()
    return int.from_bytes(h[:8], 'big') / 2 ** 64 < ratio


def place_names(code):
    marked = MARKED.match(code)
    n = int(marked.group(1)) if marked else int(CONFIG['placesPerPost'])
    return ['합성장소' + code + '-' + str(i + 1) for i in range(n)]


def caption(code):
    names = place_names(code)
    lines = [str(i + 1) + '. 서울 성수동 ' + name for i, name in enumerate(names)]
    return '성수 카페 모음\n' + '\n'.join(lines)


def sleep_s(seconds):
    if seconds > 0:
        time.sleep(seconds)


class Handler(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    server_version = 'perf-fake-provider'

    def log_message(self, fmt, *args):
        pass

    # ---- plumbing ---------------------------------------------------------------
    def body(self):
        n = int(self.headers.get('Content-Length') or 0)
        return self.rfile.read(n) if n else b''

    def send(self, status, payload=None, ctype='application/json', raw=None):
        data = raw if raw is not None else (b'' if payload is None else json.dumps(payload, ensure_ascii=False).encode())
        self.send_response(status)
        self.send_header('Content-Type', ctype)
        if status != 204:
            self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        if status != 204 and data:
            self.wfile.write(data)
        return status

    def route(self, method):
        path = urllib.parse.urlsplit(self.path).path
        if path.startswith('/__perf/'):
            return self.admin(method, path)
        if re.fullmatch(r'/(?:[A-Za-z0-9._]{1,30}/)?(?:p|reel|reels)/[A-Za-z0-9_-]{5,64}/?', path):
            return self.wrap('instagram', 'page', lambda: self.instagram(path))
        if path.startswith('/v2/'):
            op = ('cleanup' if method == 'DELETE' else 'create' if '/acts/' in path
                  else 'dataset' if '/datasets/' in path else 'observe')
            return self.wrap('apify', op, lambda: self.apify(method, path, op))
        if path.startswith('/v1beta/models/') and path.endswith(':generateContent'):
            return self.wrap('gemini', 'generate', self.gemini)
        if path == '/search/v1/local':
            return self.wrap('naver_local', 'search', self.naver_local)
        if path == '/map-geocode/v2/geocode':
            return self.wrap('naver_geocode', 'geocode', self.naver_geocode)
        if path == '/extract':
            return self.wrap('tavily', 'extract', self.tavily)
        return self.send(404, {'error': 'UNKNOWN_FAKE_ROUTE'})

    def wrap(self, provider, op, fn):
        start = now()
        concurrent = enter(provider, op)
        status = 500
        extra = {}
        try:
            result = fn()
            if isinstance(result, tuple):
                status, extra = result
            else:
                status = result
        except Exception as error:  # fake server must never hang a caller
            extra = {'error': type(error).__name__}
            try:
                status = self.send(500, {'error': 'FAKE_FAILURE'})
            except Exception:
                pass
        finally:
            leave(provider, op, start, status, concurrent, extra)

    def do_GET(self):
        self.route('GET')

    def do_POST(self):
        self.route('POST')

    def do_DELETE(self):
        self.route('DELETE')

    # ---- admin --------------------------------------------------------------------
    def admin(self, method, path):
        if path == '/__perf/health':
            return self.send(200, {'ok': True})
        if path == '/__perf/stats':
            with LOCK:
                snap = {'counts': dict(STATE['counts']), 'maxConcurrent': dict(STATE['max']),
                        'active': dict(STATE['active']), 'since': STATE['started'], 'config': CONFIG}
            return self.send(200, snap)
        if path == '/__perf/reset' and method == 'POST':
            load_config()
            reset_state()
            return self.send(200, {'ok': True, 'config': CONFIG})
        return self.send(404, {'error': 'UNKNOWN_ADMIN'})

    # ---- Instagram --------------------------------------------------------------------
    def instagram(self, path):
        c = CONFIG['instagram']
        code = [p for p in path.split('/') if p][-1]
        url = 'https://www.instagram.com/' + [p for p in path.split('/') if p][-2] + '/' + code + '/'
        fallback = ratio_hit(code, float(c['fallbackRatio']), 'apify-fallback')
        if fallback:
            sleep_s(float(c['failSeconds']))
            status = int(c.get('fallbackHttpStatus', 503))
            body = b'<!doctype html><html><head><title>Instagram</title></head><body>Login</body></html>'
            return self.send(status, raw=body, ctype='text/html; charset=UTF-8'), {'fallback': True}
        sleep_s(float(c['directSeconds']))
        text = '123 likes, 4 comments - perf.author - October 18, 2026: "' + caption(code) + '".'
        attr = html.escape(text, quote=True)
        doc = ("<!doctype html><html><head><link rel='canonical' href='" + url + "'>"
               "<meta property='og:url' content='" + url + "'>"
               '<meta name="description" content="' + attr + '">'
               '<meta property="og:description" content="' + attr + '"></head><body><div></div></body></html>')
        return self.send(200, raw=doc.encode('utf-8'), ctype='text/html; charset=UTF-8'), {'fallback': False}

    # ---- Apify ------------------------------------------------------------------------
    def run_body(self, run_id, status):
        return {'data': {'id': run_id, 'status': status, 'buildNumber': CONFIG['apify'].get('buildNumber', '0.0.798'),
                         'options': {'maxTotalChargeUsd': 0.05}, 'pricingInfo': {'pricingModel': 'PAY_PER_EVENT'},
                         'stats': {'restartCount': 0, 'rebootCount': 0, 'resurrectCount': 0},
                         'defaultDatasetId': run_id, 'defaultKeyValueStoreId': run_id,
                         'defaultRequestQueueId': run_id}}

    def apify(self, method, path, op):
        c = CONFIG['apify']
        sleep_s(float(c['httpSeconds']))
        if method == 'DELETE':
            return self.send(204)
        if op == 'create':
            body = json.loads(self.body() or b'{}')
            url = body.get('directUrls', [None])[0]
            if not isinstance(url, str):
                return self.send(400, {'error': 'NO_URL'})
            run_id = 'perf' + hashlib.sha256((url + str(now())).encode()).hexdigest()[:16]
            with LOCK:
                STATE['runs'][run_id] = {'url': url, 'created': now()}
            return self.send(201, self.run_body(run_id, 'RUNNING')), {'run': run_id}
        run_id = path.split('/')[3]
        with LOCK:
            run = STATE['runs'].get(run_id)
        if run is None:
            return self.send(404, {'error': 'UNKNOWN_RUN'})
        ready_at = run['created'] + float(c['runSeconds'])
        if op == 'dataset':
            url = run['url']
            code = [p for p in url.split('/') if p][-1]
            item = {'type': 'Image', 'shortCode': code, 'caption': caption(code), 'url': url,
                    'inputUrl': url, 'productType': 'feed'}
            return self.send(200, [item])
        query = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
        wait = float((query.get('waitForFinish') or ['0'])[0] or 0)
        left = ready_at - now()
        if left > 0 and wait > 0:
            sleep_s(min(left, wait))
        status = 'SUCCEEDED' if now() >= ready_at else 'RUNNING'
        return self.send(200, self.run_body(run_id, status)), {'runStatus': status}

    # ---- Gemini -----------------------------------------------------------------------
    @staticmethod
    def field(text):
        return {'value': text, 'evidenceQuote': text}

    def gemini(self):
        raw = self.body().decode('utf-8', 'replace')
        sleep_s(float(CONFIG['gemini']['seconds']))
        quality = 'nonCandidateMentions' in raw
        names = sorted(set(re.findall(r'합성장소[A-Za-z0-9_-]+-[0-9]+', raw)))
        places = []
        for name in names:
            place = {'placeName': self.field(name), 'branchHint': self.field(None),
                     'regionHint': self.field('서울 성수동'), 'addressHint': self.field(None),
                     'contextHint': self.field(None),
                     'attribution': {'status': 'NOT_STATED_FOR_PLACE', 'ambiguousEvidenceQuotes': []},
                     'summary': {'value': None, 'evidenceQuotes': []}, 'keywords': [], 'mentionedItems': [],
                     'businessHours': []}
            if quality:
                place['entryEvidenceQuote'] = None
            places.append(place)
        output = {'collectionContext': {'collectionRegionText': self.field('서울 성수동'),
                                        'declaredPlaceCount': self.field(None)},
                  'sourcePresentation': {'status': 'NOT_STATED', 'title': {'value': None, 'evidenceQuotes': []},
                                         'tags': []},
                  'sharedPlaceClaims': [], 'places': places}
        if quality:
            output['nonCandidateMentions'] = []
        response = {'modelVersion': CONFIG['gemini'].get('modelVersion', 'gemini-3.5-flash-lite'),
                    'candidates': [{'content': {'parts': [{'text': json.dumps(output, ensure_ascii=False)}]},
                                    'finishReason': 'STOP'}],
                    'usageMetadata': {'promptTokenCount': 100, 'candidatesTokenCount': 100, 'totalTokenCount': 200}}
        return self.send(200, response), {'places': len(places)}

    # ---- Naver ------------------------------------------------------------------------
    def naver_local(self):
        sleep_s(float(CONFIG['naver']['localSeconds']))
        query = urllib.parse.unquote_plus(urllib.parse.urlsplit(self.path).query)
        match = re.search(r'합성장소[A-Za-z0-9_-]+-[0-9]+', query)
        if not match:
            return self.send(200, {'total': 0, 'items': []})
        name = match.group(0)
        n = int(hashlib.sha256(name.encode()).hexdigest()[:4], 16) % 900 + 1
        item = {'title': name, 'category': '카페,디저트', 'roadAddress': '서울특별시 성동구 왕십리로 ' + str(n),
                'address': '서울특별시 성동구 성수동1가 ' + str(n), 'mapx': str(1270470000 + n),
                'mapy': str(375470000 + n), 'link': ''}
        return self.send(200, {'total': 1, 'items': [item]})

    def naver_geocode(self):
        sleep_s(float(CONFIG['naver']['geocodeSeconds']))
        return self.send(200, {'status': 'OK', 'errorMessage': '', 'addresses': [
            {'roadAddress': '서울특별시 성동구 왕십리로 10', 'jibunAddress': '서울특별시 성동구 성수동1가 1',
             'x': '127.0470', 'y': '37.5470'}]})

    def tavily(self):
        sleep_s(float(CONFIG['naver']['tavilySeconds']))
        request = json.loads(self.body() or b'{}')
        url = (request.get('urls') or [''])[0]
        return self.send(200, {'results': [{'url': url, 'raw_content': ''}], 'failed_results': [],
                               'usage': {'credits': 0.25}})


def main():
    global CONFIG_PATH, OUT_DIR
    parser = argparse.ArgumentParser()
    parser.add_argument('--config', required=True)
    parser.add_argument('--out', required=True)
    parser.add_argument('--host', default='127.0.0.1')
    parser.add_argument('--port', type=int, default=18999)
    args = parser.parse_args()
    CONFIG_PATH, OUT_DIR = args.config, args.out
    load_config()
    reset_state()
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    server.daemon_threads = True
    server.request_queue_size = 256
    print('perf fake provider listening on', args.host, args.port, flush=True)
    server.serve_forever()


if __name__ == '__main__':
    main()
