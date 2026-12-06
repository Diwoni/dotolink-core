#!/usr/bin/env python3
"""Local load-test runner for the extraction pipeline (fake-provider mode).

  python3 perf/bench.py build                      # bootJar + session helper + perf image
  python3 perf/bench.py up   --condition before-c1-g2
  python3 perf/bench.py run  --condition before-c1-g2 --workload trial10 [--reps 1]
  python3 perf/bench.py matrix --phase before --workload burst50
  python3 perf/bench.py summarize perf/results/<condition>/<workload>/<stamp>
  python3 perf/bench.py down [--volumes]

Per job it records accepted -> outbox published -> claimed (PROCESSING) -> provider dispatch ->
completed from PostgreSQL (perf.job_events trigger + job/outbox columns), plus fake-provider
call logs (actual concurrent calls), Worker Prometheus provider-permit wait deltas, docker stats
samples and pg_stat_statements query counts. Each repetition gets its own folder; the run folder
gets summary.json/summary.md with median and min..max across repetitions.

Never talks to a real provider: the Worker only has an internal (no-egress) network and every
provider credential is a dummy value (see perf/compose/perf.override.yml).
"""
import argparse
import concurrent.futures as futures
import datetime as dt
import hashlib
import http.client
import json
import math
import os
from pathlib import Path
import random
import statistics
import subprocess as sp
import sys
import threading
import time
import uuid

ROOT = Path(__file__).resolve().parent.parent
PERF = ROOT / 'perf'
STATE = PERF / '.state'
BUILD = PERF / '.build'
RESULTS = PERF / 'results'
PROJECT = 'dotolink-perf'
ENV_FILE = ROOT / '.env.local'
API_HOST, API_PORT = '127.0.0.1', 18080
TERMINAL = ('READY', 'NO_CANDIDATE', 'FAILED')
# Real-provider conditions make paid calls. They only run when the command line says so.
REAL_CONFIRMED = False
SUBMIT_PATH = '/api/v3/extraction-jobs'
CONTRACT_HEADER = ('X-PinPop-Place-Contract', 'neutral-v2')
PRINT = threading.Lock()


def log(*parts):
    with PRINT:
        print(*parts, flush=True)


def utc():
    return dt.datetime.now(dt.timezone.utc).isoformat()


def save(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name('.' + path.name + '.tmp')
    tmp.write_text(json.dumps(value, ensure_ascii=False, indent=2, default=str) + '\n')
    os.replace(tmp, path)


def load_matrix():
    return json.loads((PERF / 'conditions.json').read_text())


def sh(argv, *, stdin=None, timeout=600, check=True, env=None, capture=True):
    r = sp.run([str(a) for a in argv], input=stdin, text=True, capture_output=capture, timeout=timeout, env=env)
    if check and r.returncode:
        tail = (r.stderr or '')[-2000:] if capture else ''
        raise RuntimeError('command failed (%s): %s\n%s' % (r.returncode, ' '.join(map(str, argv[:6])), tail))
    return r


# ---------------------------------------------------------------- compose -----------
def compose_env(extra):
    env = {k: v for k, v in os.environ.items()
           if not k.startswith(('PINPOP_', 'APIFY_', 'MODEL_INFERENCE_', 'EXTRACTION_', 'PRESELECTION_', 'APNS_', 'PERF_'))}
    env.update({k: str(v) for k, v in extra.items()})
    return env


def stack_env(condition=None):
    """Environment that renders perf.override.yml for one condition (persisted for later calls)."""
    path = STATE / 'stack.json'
    if condition is None:
        if not path.exists():
            raise RuntimeError('stack not up: run `bench.py up --condition ...` first')
        return json.loads(path.read_text())['env']
    m = load_matrix()
    c = m['conditions'][condition]
    if c.get('placeholder'):
        raise RuntimeError('condition %s is a placeholder for the improved design' % condition)
    if c.get('providers') == 'real' and not REAL_CONFIRMED:
        raise RuntimeError('condition %s calls REAL providers (paid). Re-run with --confirm-real-providers '
                           'after the user has approved the spend.' % condition)
    image = json.loads((STATE / 'image.json').read_text())
    env = dict(m['defaults']['resources'])
    # 조건에 image가 있으면 보존해 둔 그 이미지를 쓴다(예: 개선 전 코드). 없으면 현재 코드로 빌드한 이미지.
    env.update({'PERF_BACKEND_IMAGE': c.get('image') or image['tag'], 'PERF_FAKE_OUT': str(STATE / 'fake-out'),
                'PERF_CONSUMERS': c.get('consumers', 1),
                'PERF_DISPATCH': c.get('dispatch', 'postgres-queue'), 'PERF_QUEUE_SLOTS': c.get('slots', 4),
                'PERF_ADMISSION_CAPACITY': c.get('admissionCapacity', ''),
                'PERF_PROVIDERS': c.get('providers', 'fake'),
                'PERF_DIRECT_ACQUISITION': 'false' if c.get('directAcquisition') is False else 'true',
                'PERF_WORKER_CAPACITY_PROFILE': m['geminiPermitProfiles'][str(c['geminiPermits'])],
                'PERF_API_PORT': API_PORT})
    env.update(c.get('resources', {}))
    return env


def is_real(env):
    return env.get('PERF_PROVIDERS') == 'real'


def compose(env, *args, timeout=900, check=True, capture=True, stdin=None):
    if not ENV_FILE.exists():
        raise RuntimeError('.env.local is required (local auth keys); it is never printed')
    argv = ['docker', 'compose', '--project-name', PROJECT, '--project-directory', ROOT,
            '--env-file', ENV_FILE, '-f', ROOT / 'docker-compose.dev.yml',
            '-f', PERF / 'compose' / ('perf.real.override.yml' if is_real(env) else 'perf.override.yml'),
            *(['-f', PERF / 'compose' / 'perf.crash.override.yml'] if env.get('PERF_TOPOLOGY') == 'crash' else []), *args]
    return sh(argv, timeout=timeout, check=check, env=compose_env(env), capture=capture, stdin=stdin)


def psql(env, sql, timeout=300):
    return compose(env, 'exec', '-T', 'postgres', 'psql', '-XAt', '-v', 'ON_ERROR_STOP=1',
                   '-U', 'pinpop_migrator', '-d', 'pinpop', stdin=sql, timeout=timeout).stdout


def psql_json(env, sql):
    out = psql(env, sql).strip()
    return json.loads(out) if out else None


def fake_call(env, method, path):
    code = ("import urllib.request,sys;r=urllib.request.Request('http://127.0.0.1:18999%s',method='%s');"
            "sys.stdout.write(urllib.request.urlopen(r,timeout=10).read().decode())" % (path, method))
    return json.loads(compose(env, 'exec', '-T', 'fake-provider', 'python3.12', '-I', '-c', code, timeout=60).stdout)


def worker_prometheus(env):
    text = compose(env, 'exec', '-T', 'worker', 'curl', '-sS', '-m', '10',
                   'http://127.0.0.1:8081/actuator/prometheus', timeout=60).stdout
    return [line for line in text.splitlines()
            if line.startswith(('pinpop_provider_concurrency', 'hikaricp_connections', 'jvm_threads_live',
                                'process_cpu_usage', 'jvm_memory_used_bytes'))]


# ---------------------------------------------------------------- build / up -------
def git_identity():
    sha = sh(['git', '-C', ROOT, 'rev-parse', '--short=12', 'HEAD']).stdout.strip()
    diff = sh(['git', '-C', ROOT, 'diff', 'HEAD', '--', 'backend/src', 'backend/build.gradle']).stdout
    return sha, (hashlib.sha256(diff.encode()).hexdigest()[:8] if diff else '')


def cmd_build(args):
    log('bootJar ...')
    sp.run(['./gradlew', 'bootJar', '-q'], cwd=ROOT / 'backend', check=True, timeout=1800)
    jars = [p for p in (ROOT / 'backend/build/libs').glob('*.jar') if not p.name.endswith('-plain.jar')]
    if len(jars) != 1:
        raise RuntimeError('expected one boot jar')
    BUILD.mkdir(parents=True, exist_ok=True)
    x = BUILD / 'x'
    x.mkdir(exist_ok=True)
    sh(['unzip', '-qo', jars[0], '-d', x])
    helper = BUILD / 'helper'
    helper.mkdir(exist_ok=True)
    sh(['javac', '-proc:none', '-d', helper, '-cp', '%s/BOOT-INF/classes:%s/BOOT-INF/lib/*' % (x, x),
        PERF / 'tools' / 'PerfSessions.java'])
    sh(['jar', 'cf', BUILD / 'perf-sessions.jar', '-C', helper, '.'])
    ctx = BUILD / 'image'
    ctx.mkdir(exist_ok=True)
    sh(['cp', jars[0], ctx / 'app.jar'])
    sh(['cp', BUILD / 'perf-sessions.jar', ctx / 'perf-sessions.jar'])
    sha, dirty = git_identity()
    tag = 'dotolink-perf-backend:%s%s' % (sha, '-d' + dirty if dirty else '')
    base = args.base or 'pinpop-backend:local-dev'
    log('docker build', tag, 'base', base)
    sh(['docker', 'build', '-q', '--build-arg', 'BASE=' + base, '-t', tag, '-f',
        PERF / 'compose' / 'Dockerfile.backend', ctx], timeout=900)
    image_id = sh(['docker', 'image', 'inspect', '--format', '{{.Id}}', tag]).stdout.strip()
    base_id = sh(['docker', 'image', 'inspect', '--format', '{{.Id}}', base]).stdout.strip()
    jar_sha = hashlib.sha256(jars[0].read_bytes()).hexdigest()
    save(STATE / 'image.json', {'tag': tag, 'id': image_id, 'base': base, 'baseId': base_id,
                                'gitSha': sha, 'dirtyDiffSha': dirty or None, 'jarSha256': jar_sha, 'builtAt': utc()})
    log('image', tag, image_id[:19])


PERF_SQL = r"""
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;
CREATE SCHEMA IF NOT EXISTS perf;
CREATE TABLE IF NOT EXISTS perf.job_events (
  id bigserial PRIMARY KEY, job_id uuid NOT NULL, kind text NOT NULL,
  at timestamptz(6) NOT NULL DEFAULT clock_timestamp(), detail text);
CREATE INDEX IF NOT EXISTS job_events_job ON perf.job_events(job_id);

CREATE OR REPLACE FUNCTION perf.on_job() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER
SET search_path = perf, pg_catalog AS $f$
BEGIN
  IF TG_OP = 'INSERT' THEN
    INSERT INTO perf.job_events(job_id, kind, detail) VALUES (NEW.id, 'accepted_row', NEW.status);
    RETURN NEW;
  END IF;
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    INSERT INTO perf.job_events(job_id, kind, detail) VALUES (NEW.id, 'status', NEW.status);
  END IF;
  IF NEW.attempt_count > OLD.attempt_count THEN
    INSERT INTO perf.job_events(job_id, kind, detail) VALUES (NEW.id, 'claimed', NEW.attempt_count::text);
  END IF;
  IF OLD.provider_dispatch_started_at IS NULL AND NEW.provider_dispatch_started_at IS NOT NULL THEN
    INSERT INTO perf.job_events(job_id, kind) VALUES (NEW.id, 'dispatch');
  END IF;
  IF NEW.progress_stage IS DISTINCT FROM OLD.progress_stage AND NEW.progress_stage IS NOT NULL THEN
    INSERT INTO perf.job_events(job_id, kind, detail) VALUES (NEW.id, 'stage', NEW.progress_stage);
  END IF;
  IF OLD.completed_at IS NULL AND NEW.completed_at IS NOT NULL THEN
    INSERT INTO perf.job_events(job_id, kind, detail) VALUES (NEW.id, 'completed', NEW.status);
  END IF;
  RETURN NEW;
END $f$;

CREATE OR REPLACE FUNCTION perf.on_outbox() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER
SET search_path = perf, pg_catalog AS $f$
BEGIN
  IF TG_OP = 'INSERT' THEN
    INSERT INTO perf.job_events(job_id, kind) VALUES (NEW.job_id, 'outbox_created');
    RETURN NEW;
  END IF;
  IF NEW.lease_token IS NOT NULL AND OLD.lease_token IS DISTINCT FROM NEW.lease_token THEN
    INSERT INTO perf.job_events(job_id, kind, detail) VALUES (NEW.job_id, 'relay_leased', NEW.attempt_count::text);
  END IF;
  IF OLD.published_at IS NULL AND NEW.published_at IS NOT NULL THEN
    INSERT INTO perf.job_events(job_id, kind) VALUES (NEW.job_id, 'published');
  END IF;
  RETURN NEW;
END $f$;

DROP TRIGGER IF EXISTS perf_job_events ON pinpop.extraction_jobs;
CREATE TRIGGER perf_job_events AFTER INSERT OR UPDATE ON pinpop.extraction_jobs
  FOR EACH ROW EXECUTE FUNCTION perf.on_job();
DROP TRIGGER IF EXISTS perf_outbox_events ON pinpop.extraction_job_outbox;
CREATE TRIGGER perf_outbox_events AFTER INSERT OR UPDATE ON pinpop.extraction_job_outbox
  FOR EACH ROW EXECUTE FUNCTION perf.on_outbox();
"""


def init_database(env):
    psql(env, PERF_SQL)
    # Same fixture activation the earlier local 50-job run used: shared Apify capacity 4, owned scope.
    psql(env, """
BEGIN;
UPDATE pinpop.apify_run_capacity SET account_scope='perf-owned',capacity=4,generation=1,activated_at=clock_timestamp()
 WHERE singleton AND activated_at IS NULL AND generation=0 AND NOT dispatch_enabled;
UPDATE pinpop.apify_run_capacity SET dispatch_enabled=true WHERE singleton AND account_scope='perf-owned' AND capacity=4 AND generation=1;
COMMIT;
""")
    caps = psql(env, "select string_agg(column_name||'=1000000', ', ') from information_schema.columns "
                     "where table_schema='pinpop' and table_name='paid_extraction_budget_windows' and column_name like '%\\_cap';").strip()
    if caps:
        psql(env, 'UPDATE pinpop.paid_extraction_budget_windows SET ' + caps + ';')
    row = psql_json(env, "select row_to_json(c) from (select account_scope, capacity, generation, dispatch_enabled "
                         "from pinpop.apify_run_capacity) c;")
    log('apify capacity', row)


def wait_fake(env, seconds=60):
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            return fake_call(env, 'GET', '/__perf/health')
        except Exception:
            time.sleep(1)
    raise RuntimeError('fake provider did not become healthy')


def start_provider_side(env):
    """Fake mode: (re)start the fake provider inside the Worker's network namespace.
    Real mode: make sure no fake provider is left running. Either way, prove which mode the Worker is in."""
    if is_real(env):
        sh(['docker', 'rm', '-f', PROJECT + '-fake-provider-1'], check=False)
    else:
        compose(env, 'up', '-d', '--no-deps', '--force-recreate', 'fake-provider')
        wait_fake(env)
    origin = compose(env, 'exec', '-T', 'worker', 'sh', '-c', 'printf %s "$PINPOP_PERF_FAKE_PROVIDER_ORIGIN"').stdout.strip()
    key_is_fake = compose(env, 'exec', '-T', 'worker', 'sh', '-c',
                          'case "$APIFY_API_TOKEN" in perf-fake-*) printf fake;; *) printf other;; esac').stdout.strip()
    if is_real(env) and (origin or key_is_fake == 'fake'):
        raise RuntimeError('real mode requested but the Worker still has fake-provider routing or dummy credentials')
    if not is_real(env) and (not origin or key_is_fake != 'fake'):
        raise RuntimeError('fake mode requested but the Worker is not routed to the fake provider; refusing to run')


def cmd_up(args):
    env = stack_env(args.condition)
    (STATE / 'fake-out').mkdir(parents=True, exist_ok=True)
    log('postgres + rabbitmq ...')
    compose(env, 'up', '-d', '--wait', '--wait-timeout', '180', 'postgres', 'rabbitmq')
    for one_shot in ('migrate', 'provision-auth-runtime', 'naver-local-init'):
        log(one_shot, '...')
        compose(env, 'run', '--rm', '--no-deps', '-T', one_shot, timeout=900)
    init_database(env)
    log('api + worker (dispatch=%s, consumers=%s, slots=%s, capacity=%s) ...' % (
        env['PERF_DISPATCH'], env['PERF_CONSUMERS'], env['PERF_QUEUE_SLOTS'], env['PERF_WORKER_CAPACITY_PROFILE']))
    compose(env, 'up', '-d', '--no-deps', '--force-recreate', '--wait', '--wait-timeout', '240', 'api', 'worker')
    start_provider_side(env)
    save(STATE / 'stack.json', {'condition': args.condition, 'env': env, 'at': utc()})
    log('stack up for', args.condition)


def ensure_condition(condition):
    path = STATE / 'stack.json'
    current = json.loads(path.read_text())['condition'] if path.exists() else None
    if current != condition:
        cmd_up(argparse.Namespace(condition=condition))
    return stack_env()


def cmd_down(args):
    env = stack_env() if (STATE / 'stack.json').exists() else stack_env('before-c1-g2')
    compose(env, 'down', *(['--volumes'] if args.volumes else []), timeout=600)
    if (STATE / 'stack.json').exists():
        (STATE / 'stack.json').unlink()
    log('stack down')


# ---------------------------------------------------------------- sessions / API ---
def issue_sessions(env, owners):
    out = STATE / 'sessions'
    out.mkdir(parents=True, exist_ok=True)
    os.chmod(out, 0o700)
    compose(env, 'run', '--rm', '--no-deps', '-T',
            '-e', 'PERF_BOOTSTRAP=dotolink-perf', '-e', 'PERF_OWNERS=%d' % owners,
            '-e', 'EXTRACTION_JOBS_ENABLED=false', '-e', 'EXTRACTION_JOBS_ACCEPTING_ENABLED=false',
            '-e', 'EXTRACTION_JOBS_DELIVERY_ENABLED=false', '-e', 'EXTRACTION_JOBS_WORKER_ENABLED=false',
            '-e', 'EXTRACTION_PROVIDERS_ENABLED=false', '-e', 'MODEL_INFERENCE_ENABLED=false',
            '-e', 'PLACE_RESOLUTION_ENABLED=false', '-e', 'APIFY_ENABLED=false',
            '-e', 'PINPOP_APIFY_CAPACITY_ENABLED=false', '-e', 'PINPOP_NAVER_PLACES_ENABLED=false',
            '-v', '%s:/perf-out' % out, '--entrypoint', 'java', 'api',
            '-Dloader.path=/operator/perf-sessions.jar', '-Dloader.main=PerfSessions',
            '-cp', '/app/app.jar', 'org.springframework.boot.loader.launch.PropertiesLauncher', timeout=600)
    path = out / 'sessions.json'
    os.chmod(path, 0o600)
    tokens = json.loads(path.read_text())
    if len(tokens) != owners:
        raise RuntimeError('session issuance returned %d' % len(tokens))
    for t in tokens:
        t['lock'] = threading.Lock()
    return tokens


def api_call(method, path, token=None, body=None, timeout=15):
    c = http.client.HTTPConnection(API_HOST, API_PORT, timeout=timeout)
    headers = {'Accept': 'application/json', CONTRACT_HEADER[0]: CONTRACT_HEADER[1]}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    payload = None
    if body is not None:
        headers['Content-Type'] = 'application/json'
        payload = json.dumps(body).encode()
    try:
        c.request(method, path, payload, headers)
        r = c.getresponse()
        raw = r.read(262145)
        try:
            data = json.loads(raw) if raw else {}
        except ValueError:
            data = {}
        return r.status, data
    finally:
        c.close()


def access_token(session):
    with session['lock']:
        expiry = dt.datetime.fromisoformat(session['accessExpiresAt'].replace('Z', '+00:00'))
        if expiry < dt.datetime.now(dt.timezone.utc) + dt.timedelta(seconds=90):
            code, grant = api_call('POST', '/api/v1/auth/session/refresh',
                               body={'refreshToken': session['refreshToken'], 'requestId': str(uuid.uuid4())})
            if code != 200 or not grant.get('accessToken'):
                raise RuntimeError('session refresh failed: %s' % code)
            session.update({k: grant[k] for k in ('accessToken', 'accessExpiresAt', 'refreshToken')})
        return session['accessToken']


# ---------------------------------------------------------------- inputs -----------
def make_inputs(n, ratio, spec, prefix='pf'):
    """Seeded, identical for every condition and repetition: the same n URLs in the same order,
    the same places-per-post (placesMin..placesMax) and the same round(n*ratio) Apify-fallback posts.
    Codes look like pf<tag6><index4><places><D|A>; the fake server reads places and branch from it."""
    seed = int(spec['seed'])
    rng = random.Random(seed)
    fallback = set(rng.sample(range(n), round(n * ratio)))
    places = [rng.randint(int(spec['placesMin']), int(spec['placesMax'])) for _ in range(n)]
    tag = hashlib.sha256(('%s:%d:%d' % (prefix, seed, n)).encode()).hexdigest()[:6]
    rows = []
    for i in range(n):
        code = '%s%s%04d%d%s' % (prefix, tag, i, places[i], 'A' if i in fallback else 'D')
        rows.append({'index': i, 'url': 'https://www.instagram.com/p/%s/' % code,
                     'expectApify': i in fallback, 'places': places[i]})
    return rows


def real_inputs(workload):
    """Real links from a file, in file order. No fallback or place-count expectation is known in advance."""
    urls = [r['url'] for r in json.loads((ROOT / workload['inputs']).read_text())]
    if len(urls) < workload['n'] or len(set(urls)) != len(urls):
        raise RuntimeError('real input list is shorter than n or has duplicates')
    return [{'index': i, 'url': u, 'expectApify': None, 'places': None} for i, u in enumerate(urls[:workload['n']])]


def input_digest(rows):
    return hashlib.sha256(json.dumps([r['url'] for r in rows]).encode()).hexdigest()


# ---------------------------------------------------------------- one repetition ---
class StatsSampler(threading.Thread):
    def __init__(self, ids, path, interval):
        super().__init__(daemon=True)
        self.ids, self.path, self.interval = ids, path, interval
        self.stop = threading.Event()

    def run(self):
        with open(self.path, 'w') as f:
            while not self.stop.is_set():
                t = time.time()
                r = sp.run(['docker', 'stats', '--no-stream', '--format', '{{json .}}', *self.ids],
                           capture_output=True, text=True, timeout=60)
                for line in r.stdout.splitlines():
                    try:
                        row = json.loads(line)
                    except ValueError:
                        continue
                    f.write(json.dumps({'t': t, 'name': row.get('Name'), 'cpu': row.get('CPUPerc'),
                                        'mem': row.get('MemUsage'), 'memPerc': row.get('MemPerc'),
                                        'netIO': row.get('NetIO'), 'blockIO': row.get('BlockIO'),
                                        'pids': row.get('PIDs')}) + '\n')
                f.flush()
                self.stop.wait(max(0.0, self.interval - (time.time() - t)))


def reset_database(env):
    busy = int(psql(env, "select count(*) from pinpop.extraction_jobs where completed_at is null;").strip())
    if busy:
        raise RuntimeError('%d unfinished jobs remain; not resetting' % busy)
    # Same inputs repeat across reps, so the source-context cache must go too (else Gemini is skipped).
    psql(env, """
TRUNCATE pinpop.extraction_jobs, pinpop.extraction_job_quotas, pinpop.source_context_snapshots,
         pinpop.source_context_search_terms, pinpop.source_place_contexts, pinpop.place_observation_rights,
         pinpop.apify_run_permits, perf.job_events CASCADE;
SELECT pg_stat_statements_reset();
""")
    left = psql(env, "select (select count(*) from pinpop.extraction_jobs)+(select count(*) from pinpop.extraction_job_outbox)"
                     "+(select count(*) from pinpop.source_context_snapshots)+(select count(*) from pinpop.source_place_contexts);").strip()
    if left != '0':
        raise RuntimeError('reset left %s rows' % left)


def db_snapshot(env):
    return psql_json(env, "select row_to_json(s) from (select xact_commit, xact_rollback, tup_returned, tup_fetched, "
                          "tup_inserted, tup_updated, tup_deleted, blks_hit, blks_read from pg_stat_database "
                          "where datname='pinpop') s;")


def wait_completed(env, ids, timeout):
    deadline = time.time() + timeout
    listing = ','.join("'%s'" % j for j in ids)
    while time.time() < deadline:
        n = int(psql(env, "select count(*) from pinpop.extraction_jobs where completed_at is not null and id in (%s);" % listing).strip())
        if n == len(ids):
            return
        time.sleep(1)
    raise RuntimeError('warm-up did not finish')


def warm_up(env, sessions, count, defaults, ratio):
    """Unmeasured jobs on a fresh Worker JVM; their rows are wiped before the measured run."""
    if count <= 0:
        return 0
    reset_database(env)
    rows = make_inputs(count, ratio, dict(defaults['inputs'], seed=int(defaults['inputs']['seed']) + 1), prefix='pw')
    ids = []
    for i, row in enumerate(rows):
        code, body = api_call('POST', SUBMIT_PATH, access_token(sessions[i % len(sessions)]),
                              {'url': row['url'], 'clientRequestId': str(uuid.uuid4()), 'deviceRegistrationId': None})
        if code != 202:
            raise RuntimeError('warm-up rejected: HTTP %s %s' % (code, (body or {}).get('code')))
        ids.append(body.get('job', body)['jobId'])
    wait_completed(env, ids, 900)
    return len(ids)


def run_rep(env, cond_name, workload, rep, outdir, sessions, defaults, fake_cfg):
    outdir.mkdir(parents=True, exist_ok=True)
    real = is_real(env)
    if real and (not REAL_CONFIRMED or 'inputs' not in workload):
        raise RuntimeError('real mode needs --confirm-real-providers and a workload with a real input file')
    if not real and 'inputs' in workload:
        raise RuntimeError('real links must not be sent through the fake-provider stack')
    # Real mode never warms up: every job is a paid call and would also pre-fill the source cache.
    warmed = 0 if real else warm_up(env, sessions, int(defaults.get('warmup', 0)), defaults,
                                    float(fake_cfg['instagram']['fallbackRatio']))
    reset_database(env)
    if not real:
        fake_call(env, 'POST', '/__perf/reset')
    prom_before = worker_prometheus(env)
    db_before = db_snapshot(env)
    ids = compose(env, 'ps', '-q').stdout.split()
    sampler = StatsSampler(ids, outdir / 'docker-stats.jsonl', defaults['statsIntervalSeconds'])
    sampler.start()

    inputs = real_inputs(workload) if real else make_inputs(
        workload['n'], float(fake_cfg['instagram']['fallbackRatio']), defaults['inputs'])
    rows = [dict(r, status='NOT_OFFERED') for r in inputs]
    jobs = {}               # jobId -> row index
    done = threading.Event()
    terminal = {}           # jobId -> status
    cv = threading.Condition()
    owner_rr = [0]
    owner_lock = threading.Lock()

    def submit(i):
        with owner_lock:
            session = sessions[owner_rr[0] % len(sessions)]
            owner_rr[0] += 1
        row = rows[i]
        row['clientRequestId'] = str(uuid.uuid4())
        row['offeredAt'] = time.time()
        try:
            code, body = api_call('POST', SUBMIT_PATH, access_token(session),
                              {'url': row['url'], 'clientRequestId': row['clientRequestId'], 'deviceRegistrationId': None})
        except Exception as error:
            row.update(status='TRANSPORT_ERROR', error=type(error).__name__)
            return None
        row['admittedAt'] = time.time()
        row['httpStatus'] = code
        if code != 202:
            row.update(status='REJECTED', failureCode=(body or {}).get('code'))
            return None
        job = body.get('job', body)
        row.update(status='ACCEPTED', jobId=job.get('jobId'))
        with cv:
            jobs[row['jobId']] = i
        return row['jobId']

    def poller():
        while not done.is_set():
            with cv:
                pending = [j for j in jobs if j not in terminal]
            if pending:
                listing = ','.join("'%s'" % j for j in pending)
                out = psql(env, "select coalesce(json_agg(json_build_object('id',id,'status',status)),'[]') "
                                "from pinpop.extraction_jobs where completed_at is not null and id in (%s);" % listing)
                finished = json.loads(out.strip() or '[]')
                if finished:
                    with cv:
                        for f in finished:
                            terminal[f['id']] = f['status']
                            rows[jobs[f['id']]]['clientSeenTerminalAt'] = time.time()
                        cv.notify_all()
            done.wait(defaults['pollSeconds'])

    started = time.time()
    poll = threading.Thread(target=poller, daemon=True)
    poll.start()
    n = workload['n']
    mode = workload['mode']
    deadline = started + defaults['jobTimeoutSeconds'] + (n * 60.0 / workload.get('perMinute', 1e9))
    try:
        if mode == 'burst':
            barrier = threading.Barrier(n)

            def at_once(i):
                barrier.wait()
                return submit(i)
            with futures.ThreadPoolExecutor(max_workers=n) as pool:
                list(pool.map(at_once, range(n)))
        elif mode == 'rate':
            gap = 60.0 / float(workload['perMinute'])
            with futures.ThreadPoolExecutor(max_workers=16) as pool:
                for i in range(n):
                    target = started + i * gap
                    time.sleep(max(0.0, target - time.time()))
                    pool.submit(submit, i)
        elif mode == 'slots':
            k = int(workload['slots'])
            nxt = [0]
            lock = threading.Lock()

            def lane(_):
                while True:
                    with lock:
                        i = nxt[0]
                        nxt[0] += 1
                    if i >= n:
                        return
                    job = submit(i)
                    if job is None:
                        continue
                    with cv:
                        while job not in terminal and time.time() < deadline:
                            cv.wait(1.0)
            with futures.ThreadPoolExecutor(max_workers=k) as pool:
                list(pool.map(lane, range(k)))
        else:
            raise RuntimeError('unknown mode ' + mode)
        with cv:
            while any(j not in terminal for j in jobs) and time.time() < deadline:
                cv.wait(1.0)
    finally:
        done.set()
        poll.join(timeout=10)
        time.sleep(1.0)
        sampler.stop.set()
        sampler.join(timeout=30)
    elapsed = time.time() - started
    for j, i in jobs.items():
        rows[i]['status'] = terminal.get(j, 'UNFINISHED')

    # ---- collection
    save(outdir / 'rows.json', rows)
    if jobs:
        listing = ','.join("'%s'::uuid" % j for j in jobs)
        timings = psql_json(env, """
select coalesce(json_agg(t order by t."acceptedAt"),'[]') from (
 select j.id as "jobId", j.status, j.failure_code as "failureCode", j.candidate_count as "candidateCount",
        j.attempt_count as "attempts",
        extract(epoch from j.accepted_at) as "acceptedAt",
        (select extract(epoch from min(o.created_at)) from pinpop.extraction_job_outbox o where o.job_id=j.id) as "outboxCreatedAt",
        (select extract(epoch from min(e.at)) from perf.job_events e where e.job_id=j.id and e.kind='relay_leased') as "relayLeasedAt",
        (select extract(epoch from min(o.published_at)) from pinpop.extraction_job_outbox o where o.job_id=j.id) as "publishedAt",
        (select extract(epoch from min(e.at)) from perf.job_events e where e.job_id=j.id and e.kind='claimed') as "claimedAt",
        extract(epoch from j.provider_dispatch_started_at) as "dispatchAt",
        extract(epoch from j.completed_at) as "completedAt",
        (select json_agg(json_build_object('kind',e.kind,'detail',e.detail,'at',extract(epoch from e.at)) order by e.at)
           from perf.job_events e where e.job_id=j.id) as "events"
 from pinpop.extraction_jobs j where j.id in (%s)) t;""" % listing)
    else:
        timings = []
    save(outdir / 'job-timings.json', timings)
    statements = psql_json(env, r"""
select coalesce(json_agg(s order by s.calls desc),'[]') from (
 select r.rolname as "role", s.calls, round(s.total_exec_time::numeric,3) as "totalMs",
        round(s.mean_exec_time::numeric,3) as "meanMs", s.rows, left(regexp_replace(s.query,'\s+',' ','g'),300) as "query"
 from pg_stat_statements s join pg_roles r on r.oid=s.userid
 where s.dbid=(select oid from pg_database where datname='pinpop')) s;""")
    save(outdir / 'pg-stat-statements.json', statements)
    save(outdir / 'pg-stat-database.json', {'before': db_before, 'after': db_snapshot(env)})
    prom_after = worker_prometheus(env)
    (outdir / 'worker-prometheus-before.txt').write_text('\n'.join(prom_before) + '\n')
    (outdir / 'worker-prometheus-after.txt').write_text('\n'.join(prom_after) + '\n')
    if real:
        stats = {'maxConcurrent': None, 'counts': None}
    else:
        stats = fake_call(env, 'GET', '/__perf/stats')
        save(outdir / 'fake-stats.json', stats)
        sh(['cp', STATE / 'fake-out' / 'calls.jsonl', outdir / 'fake-calls.jsonl'])
    logs = compose(env, 'logs', '--no-color', '--timestamps', '--since', dt.datetime.fromtimestamp(started - 2, dt.timezone.utc).isoformat(),
                   'worker', check=False).stdout
    keep = [l for l in logs.splitlines() if any(k in l for k in (
        'extraction_job event=', 'source_acquisition method=', 'provider_', 'WARN', 'ERROR'))]
    (outdir / 'worker-log-excerpt.txt').write_text('\n'.join(keep[-5000:]) + '\n')
    summary = summarize_rep(rows, timings, statements, stats, prom_before, prom_after,
                            outdir / 'docker-stats.jsonl', elapsed, db_before, json.loads((outdir / 'pg-stat-database.json').read_text())['after'])
    # Fake providers never fail, so any non-success is a tooling problem. Real links can legitimately end
    # FAILED (deleted post, provider error): there only an unaccepted or unfinished job invalidates the run.
    acceptable = ('READY', 'NO_CANDIDATE', 'FAILED') if real else ('READY', 'NO_CANDIDATE')
    invalid = {k: v for k, v in summary['counts'].items() if k not in acceptable}
    acquisition = {}
    for line in keep:
        if 'source_acquisition method=' in line:
            fields = dict(part.split('=', 1) for part in line.split() if '=' in part)
            key = '%s %s %s' % (fields.get('method'), fields.get('outcome'), fields.get('reason'))
            acquisition[key] = acquisition.get(key, 0) + 1
    summary.update({'valid': not invalid, 'invalidReasons': invalid, 'warmupJobsExcluded': warmed,
                    'providers': dict(summary['providers'], mode='real' if real else 'fake'),
                    'directAcquisitionLog': acquisition,
                    'failureCodes': sorted({(t.get('failureCode') or '') for t in timings if t.get('status') == 'FAILED'}),
                    'inputSha256': input_digest(inputs),
                    'apifyFallbackIndices': None if real else [r['index'] for r in inputs if r['expectApify']],
                    'placesPerPost': None if real else [r['places'] for r in inputs]})
    summary.update({'condition': cond_name, 'workload': workload, 'rep': rep,
                    'apifyFallbackRatio': None if real else float(fake_cfg['instagram']['fallbackRatio']),
                    'apifyFallbackJobs': None if real else sum(1 for r in rows if r['expectApify'])})
    save(outdir / 'summary.json', summary)
    return summary


# ---------------------------------------------------------------- statistics -------
def pct(values, p):
    x = sorted(v for v in values if v is not None)
    if not x:
        return None
    k = (len(x) - 1) * p
    lo, hi = math.floor(k), math.ceil(k)
    return x[lo] + (x[hi] - x[lo]) * (k - lo)


def dist(values):
    x = [v for v in values if v is not None]
    if not x:
        return {'n': 0}
    return {'n': len(x), 'mean': sum(x) / len(x), 'p50': pct(x, .5), 'p90': pct(x, .9), 'p95': pct(x, .95),
            'min': min(x), 'max': max(x)}


def gap(t, a, b):
    return t[b] - t[a] if t.get(a) is not None and t.get(b) is not None else None


def peak_overlap(intervals):
    points = []
    for s, e in intervals:
        if s is not None and e is not None:
            points += [(s, 1), (e, -1)]
    active = peak = 0
    for _, inc in sorted(points, key=lambda p: (p[0], p[1])):
        active += inc
        peak = max(peak, active)
    return peak


def parse_prom(lines):
    out = {}
    for line in lines:
        if line.startswith('#') or ' ' not in line:
            continue
        key, value = line.rsplit(' ', 1)
        try:
            out[key] = float(value)
        except ValueError:
            pass
    return out


def permit_waits(before, after):
    b, a = parse_prom(before), parse_prom(after)
    result = {}
    for key, value in a.items():
        if not key.startswith(('pinpop_provider_concurrency_stage_wait', 'pinpop_provider_concurrency_admission_wait')):
            continue
        name, _, labels = key.partition('{')
        labels = labels.rstrip('}')
        stage = next((p.split('=', 1)[1].strip('"') for p in labels.split(',') if p.startswith('stage=')), 'admission')
        metric = name.rsplit('_', 1)[-1]
        if metric not in ('count', 'sum', 'max'):
            continue
        slot = result.setdefault(stage, {'count': 0.0, 'sumSeconds': 0.0, 'maxSeconds': 0.0})
        if metric == 'max':
            slot['maxSeconds'] = max(slot['maxSeconds'], value)
        else:
            slot['count' if metric == 'count' else 'sumSeconds'] += value - b.get(key, 0.0)
    for slot in result.values():
        slot['meanSeconds'] = slot['sumSeconds'] / slot['count'] if slot['count'] else None
    return result


def parse_size(text):
    text = (text or '').strip()
    units = {'B': 1, 'KiB': 1024, 'MiB': 1024 ** 2, 'GiB': 1024 ** 3, 'kB': 1e3, 'MB': 1e6, 'GB': 1e9}
    for u in sorted(units, key=len, reverse=True):
        if text.endswith(u):
            try:
                return float(text[:-len(u)]) * units[u]
            except ValueError:
                return None
    return None


def docker_summary(path):
    per = {}
    if not Path(path).exists():
        return per
    for line in Path(path).read_text().splitlines():
        row = json.loads(line)
        name = (row.get('name') or '').replace(PROJECT + '-', '')
        cpu = float((row.get('cpu') or '0%').rstrip('%') or 0)
        mem = parse_size((row.get('mem') or '').split('/')[0])
        slot = per.setdefault(name, {'cpu': [], 'mem': []})
        slot['cpu'].append(cpu)
        if mem is not None:
            slot['mem'].append(mem)
    return {k: {'samples': len(v['cpu']), 'cpuPercentMean': statistics.mean(v['cpu']) if v['cpu'] else None,
                'cpuPercentMax': max(v['cpu']) if v['cpu'] else None,
                'memMiBMax': max(v['mem']) / 2 ** 20 if v['mem'] else None} for k, v in per.items()}


def summarize_rep(rows, timings, statements, fake, prom_before, prom_after, stats_path, elapsed, db_before, db_after):
    counts = {}
    for r in rows:
        counts[r['status']] = counts.get(r['status'], 0) + 1
    accepted = [t['acceptedAt'] for t in timings if t.get('acceptedAt')]
    completed = [t['completedAt'] for t in timings if t.get('completedAt')]
    claims = sorted(t['claimedAt'] for t in timings if t.get('claimedAt'))
    publishes = sorted(t['publishedAt'] for t in timings if t.get('publishedAt'))
    dequeues = sorted(t['relayLeasedAt'] for t in timings if t.get('relayLeasedAt'))
    makespan = (max(completed) - min(accepted)) if accepted and completed else None
    app_calls = [s for s in statements or [] if s['role'] != 'pinpop_migrator']
    total_calls = sum(s['calls'] for s in app_calls)
    terminal = sum(counts.get(s, 0) for s in TERMINAL)
    return {
        'elapsedSeconds': elapsed,
        'makespanSeconds': makespan,
        'counts': counts,
        'terminal': terminal,
        'throughputPerMinute': terminal * 60 / makespan if makespan else None,
        'stages': {
            'acceptToDequeue': dist([gap(t, 'acceptedAt', 'relayLeasedAt') for t in timings]),
            'dequeueToClaim': dist([gap(t, 'relayLeasedAt', 'claimedAt') for t in timings]),
            'acceptToPublish': dist([gap(t, 'acceptedAt', 'publishedAt') for t in timings]),
            'publishToClaim': dist([gap(t, 'publishedAt', 'claimedAt') for t in timings]),
            'claimToDispatch': dist([gap(t, 'claimedAt', 'dispatchAt') for t in timings]),
            'dispatchToComplete': dist([gap(t, 'dispatchAt', 'completedAt') for t in timings]),
            'acceptToClaim': dist([gap(t, 'acceptedAt', 'claimedAt') for t in timings]),
            'acceptToComplete': dist([gap(t, 'acceptedAt', 'completedAt') for t in timings]),
        },
        # Client-side: POST sent -> 202 received. In a burst all requests are sent at the same instant.
        'admissionLatencySeconds': dist([r['admittedAt'] - r['offeredAt'] for r in rows
                                         if r.get('admittedAt') and r.get('offeredAt')]),
        'claimIntervalSeconds': dist([b - a for a, b in zip(claims, claims[1:])]),
        'publishIntervalSeconds': dist([b - a for a, b in zip(publishes, publishes[1:])]),
        'dequeueIntervalSeconds': dist([b - a for a, b in zip(dequeues, dequeues[1:])]),
        'peakJobsInProcessing': peak_overlap([(t.get('claimedAt'), t.get('completedAt')) for t in timings]),
        'providers': {'maxConcurrent': fake.get('maxConcurrent'), 'counts': fake.get('counts')},
        'permitWait': permit_waits(prom_before, prom_after),
        'db': {'statementCalls': total_calls, 'statementCallsPerJob': total_calls / len(timings) if timings else None,
               'byRole': {role: sum(s['calls'] for s in app_calls if s['role'] == role)
                          for role in sorted({s['role'] for s in app_calls})},
               'xactCommitDelta': (db_after or {}).get('xact_commit', 0) - (db_before or {}).get('xact_commit', 0)},
        'docker': docker_summary(stats_path),
        'failures': [{'index': r['index'], 'status': r['status'], 'code': r.get('failureCode')}
                     for r in rows if r['status'] not in ('READY', 'NO_CANDIDATE')],
    }


def _g(path):
    def get(s):
        for k in path:
            s = (s or {}).get(k) if isinstance(s, dict) else None
        return s
    return get


KEY_METRICS = [
    ('elapsed (first accept->last complete) s', _g(['makespanSeconds'])),
    ('throughput jobs/min', _g(['throughputPerMinute'])),
    ('E2E p50 s', _g(['stages', 'acceptToComplete', 'p50'])),
    ('E2E p95 s', _g(['stages', 'acceptToComplete', 'p95'])),
    ('queue wait (accept->claim) p50 s', _g(['stages', 'acceptToClaim', 'p50'])),
    ('queue wait (accept->claim) p95 s', _g(['stages', 'acceptToClaim', 'p95'])),
    ('accept->dequeue p50 s', _g(['stages', 'acceptToDequeue', 'p50'])),
    ('accept->dequeue p95 s', _g(['stages', 'acceptToDequeue', 'p95'])),
    ('dequeue interval p50 s', _g(['dequeueIntervalSeconds', 'p50'])),
    ('accept->publish p50 s', _g(['stages', 'acceptToPublish', 'p50'])),
    ('accept->publish p95 s', _g(['stages', 'acceptToPublish', 'p95'])),
    ('publish->claim p50 s', _g(['stages', 'publishToClaim', 'p50'])),
    ('dispatch->complete p50 s', _g(['stages', 'dispatchToComplete', 'p50'])),
    ('relay publish interval p50 s', _g(['publishIntervalSeconds', 'p50'])),
    ('job start (claim) interval p50 s', _g(['claimIntervalSeconds', 'p50'])),
    ('peak jobs in processing', _g(['peakJobsInProcessing'])),
    ('gemini max concurrent', _g(['providers', 'maxConcurrent', 'gemini'])),
    ('apify max concurrent', _g(['providers', 'maxConcurrent', 'apify'])),
    ('naver_local max concurrent', _g(['providers', 'maxConcurrent', 'naver_local'])),
    ('instagram max concurrent', _g(['providers', 'maxConcurrent', 'instagram'])),
    ('gemini permit wait mean s', _g(['permitWait', 'GEMINI', 'meanSeconds'])),
    ('gemini permit wait max s', _g(['permitWait', 'GEMINI', 'maxSeconds'])),
    ('apify permit wait mean s', _g(['permitWait', 'APIFY', 'meanSeconds'])),
    ('naver_local permit wait mean s', _g(['permitWait', 'NAVER_LOCAL', 'meanSeconds'])),
    ('API admission latency p50 s', _g(['admissionLatencySeconds', 'p50'])),
    ('API admission latency p95 s', _g(['admissionLatencySeconds', 'p95'])),
    ('rejected', lambda s: s['counts'].get('REJECTED', 0) + s['counts'].get('TRANSPORT_ERROR', 0)),
    ('failed', lambda s: s['counts'].get('FAILED', 0)),
    ('unfinished', lambda s: s['counts'].get('UNFINISHED', 0)),
    ('db statement calls (app roles)', _g(['db', 'statementCalls'])),
    ('db statement calls / job', _g(['db', 'statementCallsPerJob'])),
    ('worker cpu% mean', _g(['docker', 'worker-1', 'cpuPercentMean'])),
    ('worker mem MiB max', _g(['docker', 'worker-1', 'memMiBMax'])),
    ('api cpu% mean', _g(['docker', 'api-1', 'cpuPercentMean'])),
    ('postgres cpu% mean', _g(['docker', 'postgres-1', 'cpuPercentMean'])),
]


def cmd_summarize(args):
    run_dir = Path(args.run_dir)
    reps = [json.loads(p.read_text()) for p in sorted(run_dir.glob('rep-*/summary.json'))]
    if not reps:
        raise RuntimeError('no rep summaries under ' + str(run_dir))
    meta = json.loads((run_dir / 'run.json').read_text()) if (run_dir / 'run.json').exists() else {}
    table = {}
    for name, fn in KEY_METRICS:
        vals = []
        for s in reps:
            try:
                vals.append(fn(s))
            except (KeyError, TypeError):
                vals.append(None)
        x = [v for v in vals if v is not None]
        table[name] = {'values': vals, 'median': statistics.median(x) if x else None,
                       'min': min(x) if x else None, 'max': max(x) if x else None}
    fallback = (meta.get('fakeConfig') or {}).get('instagram', {}).get('fallbackRatio')
    result = {'condition': meta.get('condition'), 'workload': meta.get('workload'), 'reps': len(reps),
              'apifyFallbackRatio': fallback,
              'apifyFallbackJobs': [sum(1 for r in json.loads(p.read_text()) if r.get('expectApify'))
                                    for p in sorted(run_dir.glob('rep-*/rows.json'))],
              'allTerminal': all(s['terminal'] == s['workload']['n'] for s in reps),
              'admissionLimits': meta.get('admissionLimits'), 'validReps': [s.get('valid') for s in reps],
              'metrics': table, 'counts': [s['counts'] for s in reps]}
    save(run_dir / 'summary.json', result)
    lines = ['# %s / %s' % (meta.get('condition'), (meta.get('workload') or {}).get('name')), '',
             '- reps: %d, all terminal: %s' % (len(reps), result['allTerminal']),
             '- Apify fallback ratio: %s (fallback jobs per rep: %s)' % (fallback, result['apifyFallbackJobs']),
             '- admission limits: %s' % json.dumps(meta.get('admissionLimits'), ensure_ascii=False),
             '- valid reps: %s, warm-up jobs excluded per rep: %s' % ([s.get('valid') for s in reps], [s.get('warmupJobsExcluded') for s in reps]),
             '- counts per rep: %s' % json.dumps(result['counts'], ensure_ascii=False), '',
             '| metric | median | min..max | per rep |', '|---|---:|---:|---|']

    def f(v):
        return '-' if v is None else ('%.2f' % v if isinstance(v, float) else str(v))
    for name, row in table.items():
        lines.append('| %s | %s | %s..%s | %s |' % (name, f(row['median']), f(row['min']), f(row['max']),
                                                   ', '.join(f(v) for v in row['values'])))
    (run_dir / 'summary.md').write_text('\n'.join(lines) + '\n')
    print('\n'.join(lines))
    return result


# ---------------------------------------------------------------- run / matrix -----
def environment_record(env):
    info = json.loads(sh(['docker', 'info', '--format', '{{json .}}']).stdout)
    limits = {}
    for cid in compose(env, 'ps', '-q').stdout.split():
        d = json.loads(sh(['docker', 'inspect', cid]).stdout)[0]
        limits[d['Name'].lstrip('/')] = {'nanoCpus': d['HostConfig'].get('NanoCpus'),
                                         'memoryBytes': d['HostConfig'].get('Memory'),
                                         'image': d['Image'][:19]}
    host = {'ncpu': sh(['sysctl', '-n', 'hw.ncpu'], check=False).stdout.strip(),
            'memBytes': sh(['sysctl', '-n', 'hw.memsize'], check=False).stdout.strip()}
    return {'dockerVm': {'ncpu': info.get('NCPU'), 'memTotalBytes': info.get('MemTotal'),
                         'serverVersion': info.get('ServerVersion'), 'os': info.get('OperatingSystem')},
            'host': host, 'containers': limits}


ADMISSION_LIMITS = {
    'switch': 'PINPOP_PERF_ADMISSION_LIMITS_DISABLED=true (API, perf stack only)',
    'ownerNonterminal': 'Integer.MAX_VALUE (product 3)', 'ownerHourly': 'Integer.MAX_VALUE (product 20)',
    'ownerDaily': 'Integer.MAX_VALUE (product 100)', 'globalNonterminal': 'Integer.MAX_VALUE (product 100)',
    'globalDaily': 'Integer.MAX_VALUE (product 500)',
    'authDbPool': 'size 5 (product), checkout timeout 2000 ms via PINPOP_PERF_AUTH_DB_CONNECTION_TIMEOUT_MILLIS (product 500 ms), API and Worker',
    'remainingDbCheck': 'extraction_job_quotas.accepted_count <= 100 per owner per UTC day; reset every rep',
}


def admission_record(env):
    value = compose(env, 'exec', '-T', 'api', 'sh', '-c', 'printf %s "$PINPOP_PERF_ADMISSION_LIMITS_DISABLED"').stdout.strip()
    if value != 'true':
        raise RuntimeError('API admission limits are not disabled in the perf stack')
    timeout = compose(env, 'exec', '-T', 'api', 'sh', '-c', 'printf %s "$PINPOP_PERF_AUTH_DB_CONNECTION_TIMEOUT_MILLIS"').stdout.strip()
    return dict(ADMISSION_LIMITS, observedApiEnv=value, observedAuthDbTimeoutMillis=timeout)


def switch_worker(condition):
    """Fresh Worker JVM (and its fake-provider namespace) for this condition; API/DB/MQ stay up."""
    if not (STATE / 'stack.json').exists():
        cmd_up(argparse.Namespace(condition=condition))
    previous = json.loads((STATE / 'stack.json').read_text())['env']
    env = stack_env(condition)
    if (previous.get('PERF_DISPATCH', 'broker') != env['PERF_DISPATCH']
            or previous.get('PERF_BACKEND_IMAGE') != env['PERF_BACKEND_IMAGE']
            or previous.get('PERF_PROVIDERS', 'fake') != env['PERF_PROVIDERS']):
        # The API must run the same image and the same provider mode (credentials) as the Worker.
        compose(env, 'up', '-d', '--no-deps', '--force-recreate', '--wait', '--wait-timeout', '240', 'api')
    if is_real(env) != is_real(previous):
        # Switching mode changes the Worker's networks; drop the old fake provider first (it pins the namespace).
        sh(['docker', 'rm', '-f', PROJECT + '-fake-provider-1'], check=False)
    compose(env, 'up', '-d', '--no-deps', '--force-recreate', '--wait', '--wait-timeout', '240', 'worker')
    start_provider_side(env)
    save(STATE / 'stack.json', {'condition': condition, 'env': env, 'at': utc()})
    return env


def campaign_order(plan):
    """Rotate condition order per repetition so time-of-run effects do not pile on one condition."""
    if 'runs' in plan:
        return [tuple(r) for r in plan['runs']]
    order = []
    conds = plan['rotation']
    for rep in range(1, plan['reps'] + 1):
        shift = (rep - 1) % len(conds)
        rotated = conds[shift:] + conds[:shift]
        for workload in plan['workloads']:
            for cond in rotated:
                order.append((cond, workload, rep))
        for cond, workload in plan.get('extra', []):
            order.append((cond, workload, rep))
    return order


def cmd_campaign(args):
    m = load_matrix()
    plan = m['campaigns'][args.plan]
    defaults = dict(m['defaults'])
    defaults['warmup'] = plan.get('warmup', 0)
    defaults.update(plan.get('defaults', {}))
    order = campaign_order(plan)
    if args.limit:
        order = order[:args.limit]
    real_runs = [(c, w) for c, w, _ in order if m['conditions'][c].get('providers') == 'real']
    if real_runs:
        jobs = sum(m['workloads'][w]['n'] for _, w in real_runs)
        if not REAL_CONFIRMED:
            raise RuntimeError('plan %s makes REAL provider calls: %d runs, %d jobs in total (each job = 1 Instagram fetch, '
                               'possibly 1 Apify run, 1-2 Gemini calls, several Naver searches). Re-run with '
                               '--confirm-real-providers after the user has approved the spend.' % (args.plan, len(real_runs), jobs))
        log('REAL provider calls confirmed on the command line: %d runs, %d jobs' % (len(real_runs), jobs))
    if args.resume:
        root = Path(args.resume)
    else:
        root = RESULTS / 'campaigns' / ('%s-%s' % (args.plan, dt.datetime.now(dt.timezone.utc).strftime('%Y%m%dT%H%M%SZ')))
        root.mkdir(parents=True)
    fake_cfg = json.loads((ROOT / defaults['fakeConfig']).read_text())
    image = json.loads((STATE / 'image.json').read_text())
    save(root / 'campaign.json', {'plan': args.plan, 'spec': plan, 'order': order, 'startedAt': utc(),
                                  'image': image, 'fakeConfig': fake_cfg, 'inputs': defaults['inputs'],
                                  'admissionLimits': ADMISSION_LIMITS, 'limit': args.limit})
    progress = root / 'progress.jsonl'

    def note(**kv):
        kv['at'] = utc()
        with open(progress, 'a') as f:
            f.write(json.dumps(kv, ensure_ascii=False, default=str) + '\n')
        log(json.dumps(kv, ensure_ascii=False, default=str))

    for k, (cond, wname, rep) in enumerate(order, 1):
        cell = root / cond / wname
        out = cell / ('rep-%d' % rep)
        if (out / 'summary.json').exists():
            continue
        workload = dict(m['workloads'][wname], name=wname)
        note(event='start', run=k, of=len(order), condition=cond, workload=wname, rep=rep)
        try:
            env = switch_worker(cond)
            if not (cell / 'run.json').exists():
                save(cell / 'run.json', {'condition': cond, 'conditionSpec': m['conditions'][cond], 'workload': workload,
                                         'reps': plan['reps'], 'image': image, 'fakeConfig': fake_cfg,
                                         'inputs': defaults['inputs'], 'admissionLimits': admission_record(env),
                                         'stackEnv': {k2: v for k2, v in env.items() if k2.startswith('PERF_') and k2 != 'PERF_FAKE_OUT'},
                                         'environment': environment_record(env), 'campaign': str(root)})
            sessions = issue_sessions(env, defaults['owners'])
            s = run_rep(env, cond, workload, rep, out, sessions, defaults, fake_cfg)
        except Exception as error:
            note(event='error', run=k, condition=cond, workload=wname, rep=rep, error=str(error)[:2000])
            raise
        note(event='done', run=k, condition=cond, workload=wname, rep=rep, valid=s['valid'], counts=s['counts'],
             makespan=s['makespanSeconds'], e2eP50=s['stages']['acceptToComplete'].get('p50'))
        if not s['valid']:
            note(event='stopped', reason='invalid repetition (rejected/failed/unfinished)', invalid=s['invalidReasons'],
                 folder=str(out))
            raise SystemExit(2)
        time.sleep(args.cooldown)
    for cell in sorted({(c, w) for c, w, _ in order}):
        cmd_summarize(argparse.Namespace(run_dir=root / cell[0] / cell[1]))
    campaign_table(root, order)
    note(event='finished', folder=str(root))


def campaign_table(root, order):
    rows = ['# campaign %s' % root.name, '',
            'median (min..max) over repetitions. Same seeded inputs in every run.', '']
    cells = sorted({(c, w) for c, w, _ in order}, key=lambda x: (x[1], x[0]))
    names = [n for n, _ in KEY_METRICS]
    rows.append('| metric | ' + ' | '.join('%s / %s' % c for c in cells) + ' |')
    rows.append('|---|' + '---:|' * len(cells))
    data = {c: json.loads((root / c[0] / c[1] / 'summary.json').read_text()) for c in cells}

    def f(v):
        return '-' if v is None else ('%.2f' % v if isinstance(v, float) else str(v))
    for n in names:
        rows.append('| %s | ' % n + ' | '.join(
            '%s (%s..%s)' % (f(data[c]['metrics'][n]['median']), f(data[c]['metrics'][n]['min']), f(data[c]['metrics'][n]['max']))
            for c in cells) + ' |')
    (root / 'summary.md').write_text('\n'.join(rows) + '\n')
    save(root / 'summary.json', {'cells': {'%s/%s' % c: data[c] for c in cells}})
    print('\n'.join(rows))


def cmd_run(args):
    m = load_matrix()
    defaults = dict(m['defaults'])
    workload = dict(m['workloads'][args.workload])
    workload['name'] = args.workload
    reps = args.reps or defaults['reps']
    env = ensure_condition(args.condition)
    fake_cfg = json.loads((ROOT / defaults['fakeConfig']).read_text())
    stamp = dt.datetime.now(dt.timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    run_dir = RESULTS / args.condition / args.workload / stamp
    run_dir.mkdir(parents=True)
    sessions = issue_sessions(env, defaults['owners'])
    save(run_dir / 'run.json', {'condition': args.condition, 'conditionSpec': m['conditions'][args.condition],
                                'workload': workload, 'reps': reps, 'startedAt': utc(),
                                'image': json.loads((STATE / 'image.json').read_text()),
                                'stackEnv': {k: v for k, v in env.items() if k.startswith('PERF_') and k != 'PERF_FAKE_OUT'},
                                'fakeConfig': fake_cfg, 'environment': environment_record(env),
                                'inputs': defaults['inputs'], 'admissionLimits': admission_record(env),
                                'measurement': {
                                    'claimedAt': 'perf.job_events trigger: first attempt_count increment (status -> PROCESSING)',
                                    'publishedAt': 'min(extraction_job_outbox.published_at); in postgres-queue mode this is set when the job is settled, so use dequeue instead',
                                    'relayLeasedAt (dequeue)': 'perf.job_events: first lease on the queue row (Relay pick in broker mode, Poller pick in postgres-queue mode)',
                                    'dispatchAt': 'extraction_jobs.provider_dispatch_started_at',
                                    'completion detection': 'runner polls DB as pinpop_migrator (excluded from app query counts)',
                                    'dbQueries': 'pg_stat_statements track=top, roles other than pinpop_migrator'}})
    for rep in range(1, reps + 1):
        log('[%s/%s] rep %d/%d ...' % (args.condition, args.workload, rep, reps))
        s = run_rep(env, args.condition, workload, rep, run_dir / ('rep-%d' % rep), sessions, defaults, fake_cfg)
        log('  terminal %d/%d  makespan %.1fs  e2e p50 %s  counts %s' % (
            s['terminal'], workload['n'], s['makespanSeconds'] or -1,
            s['stages']['acceptToComplete'].get('p50'), s['counts']))
        if rep < reps:
            time.sleep(args.cooldown)
    cmd_summarize(argparse.Namespace(run_dir=run_dir))
    log('results:', run_dir)
    return run_dir


# ---------------------------------------------------------------- crash recovery ----
def db_now(env):
    return float(psql(env, "select extract(epoch from clock_timestamp());").strip())


def job_states(env, ids):
    listing = ','.join("'%s'" % j for j in ids)
    return psql_json(env, """
select coalesce(json_agg(json_build_object('id', id, 'status', status, 'attempts', attempt_count,
  'dispatched', provider_dispatch_started_at is not null, 'completed', completed_at is not null,
  'failureCode', failure_code)), '[]') from pinpop.extraction_jobs where id in (%s);""" % listing)


def cmd_crash(args):
    """Kill the Worker (SIGKILL) while jobs are in flight, restart it, and record what happens to every job.
    Fake providers only."""
    m = load_matrix()
    if m['conditions'][args.condition].get('providers') == 'real':
        raise RuntimeError('the crash experiment runs on fake providers only')
    defaults = dict(m['defaults'])
    fake_cfg = json.loads((ROOT / defaults['fakeConfig']).read_text())
    switch_worker(args.condition)          # right image/API for this condition, normal topology
    env = dict(stack_env(args.condition), PERF_TOPOLOGY='crash')
    # Re-create Worker and fake provider in the crash topology: the fake provider owns the network
    # namespace, so it stays up while the Worker is killed and restarted.
    for name in ('worker', 'fake-provider'):
        sh(['docker', 'rm', '-f', '%s-%s-1' % (PROJECT, name)], check=False)
    (STATE / 'stack.json').unlink()          # the next normal command must bring the stack up again
    compose(env, 'up', '-d', '--no-deps', 'fake-provider')
    compose(env, 'up', '-d', '--no-deps', '--wait', '--wait-timeout', '240', 'worker')
    wait_fake(env)
    out = RESULTS / 'crash' / args.condition / dt.datetime.now(dt.timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    out.mkdir(parents=True)
    sessions = issue_sessions(env, defaults['owners'])
    reset_database(env)
    fake_call(env, 'POST', '/__perf/reset')
    inputs = make_inputs(args.n, float(fake_cfg['instagram']['fallbackRatio']), defaults['inputs'])
    ids = []
    for i, row in enumerate(inputs):
        code, body = api_call('POST', SUBMIT_PATH, access_token(sessions[i % len(sessions)]),
                              {'url': row['url'], 'clientRequestId': str(uuid.uuid4()), 'deviceRegistrationId': None})
        if code != 202:
            raise RuntimeError('submission rejected: HTTP %s' % code)
        ids.append(body.get('job', body)['jobId'])
    log('submitted', len(ids), 'jobs; waiting for', args.kill_after_completed, 'completions before the kill')
    deadline = time.time() + 600
    while time.time() < deadline:
        if sum(1 for j in job_states(env, ids) if j['completed']) >= args.kill_after_completed:
            break
        time.sleep(0.3)
    worker = PROJECT + '-worker-1'
    sh(['docker', 'kill', '--signal', 'KILL', worker])
    killed_at = db_now(env)
    at_kill = {j['id']: j for j in job_states(env, ids)}

    def category(j):
        if j['completed']:
            return 'completedBeforeKill'
        if j['status'] == 'PROCESSING':
            return 'inFlightProviderCallStarted' if j['dispatched'] else 'inFlightClaimedOnly'
        return 'waitingInQueue'
    categories = {jid: category(j) for jid, j in at_kill.items()}
    log('killed worker; state at kill:', {c: list(categories.values()).count(c) for c in sorted(set(categories.values()))})
    time.sleep(args.downtime)
    compose(env, 'up', '-d', '--no-deps', '--wait', '--wait-timeout', '240', 'worker')
    healthy_at = db_now(env)
    fake_call(env, 'GET', '/__perf/health')     # the fake provider never went down
    log('worker healthy again %.1fs after the kill' % (healthy_at - killed_at))
    deadline = time.time() + args.timeout
    while time.time() < deadline:
        states = job_states(env, ids)
        if all(j['completed'] for j in states):
            break
        time.sleep(1)
    listing = ','.join("'%s'::uuid" % j for j in ids)
    timings = psql_json(env, """
select coalesce(json_agg(t),'[]') from (
 select j.id as "jobId", j.status, j.failure_code as "failureCode", j.retryable, j.attempt_count as "attempts",
        extract(epoch from j.accepted_at) as "acceptedAt", extract(epoch from j.completed_at) as "completedAt",
        (select json_agg(json_build_object('kind',e.kind,'detail',e.detail,'at',extract(epoch from e.at)) order by e.at)
           from perf.job_events e where e.job_id=j.id) as "events"
 from pinpop.extraction_jobs j where j.id in (%s)) t;""" % listing)
    by_cat = {}
    first_claim_after = None
    for t in timings:
        cat = categories[t['jobId']]
        events = t['events'] or []
        claims = [e['at'] for e in events if e['kind'] == 'claimed']
        dispatches = [e['at'] for e in events if e['kind'] == 'dispatch']
        for c in claims:
            if c > killed_at and (first_claim_after is None or c < first_claim_after):
                first_claim_after = c
        slot = by_cat.setdefault(cat, {'jobs': 0, 'final': {}, 'secondsFromKillToFinal': [], 'claimEvents': [],
                                       'providerDispatchEvents': [], 'unfinished': 0})
        slot['jobs'] += 1
        key = t['status'] + (':' + t['failureCode'] if t.get('failureCode') else '')
        slot['final'][key] = slot['final'].get(key, 0) + 1
        slot['claimEvents'].append(len(claims))
        slot['providerDispatchEvents'].append(len(dispatches))
        if t.get('completedAt') is None:
            slot['unfinished'] += 1
        elif cat != 'completedBeforeKill':
            slot['secondsFromKillToFinal'].append(t['completedAt'] - killed_at)
    for slot in by_cat.values():
        x = slot.pop('secondsFromKillToFinal')
        slot['secondsFromKillToFinal'] = dist(x)
        slot['maxClaimEventsPerJob'] = max(slot.pop('claimEvents'))
        slot['maxProviderDispatchEventsPerJob'] = max(slot.pop('providerDispatchEvents'))
    summary = {'condition': args.condition, 'conditionSpec': m['conditions'][args.condition], 'jobs': args.n,
               'killAfterCompleted': args.kill_after_completed, 'downtimeSeconds': args.downtime,
               'secondsKillToWorkerHealthy': healthy_at - killed_at,
               'secondsKillToFirstClaim': None if first_claim_after is None else first_claim_after - killed_at,
               'secondsKillToAllFinal': (max(t['completedAt'] for t in timings) - killed_at)
               if all(t.get('completedAt') for t in timings) else None,
               'lostJobs': sum(1 for t in timings if t.get('completedAt') is None),
               'jobsWithMoreThanOneProviderDispatch': sum(
                   1 for t in timings if sum(1 for e in (t['events'] or []) if e['kind'] == 'dispatch') > 1),
               'byStateAtKill': by_cat, 'image': env['PERF_BACKEND_IMAGE'], 'fakeConfig': fake_cfg}
    save(out / 'job-timings.json', timings)
    save(out / 'state-at-kill.json', {'killedAt': killed_at, 'jobs': at_kill, 'categories': categories})
    summary['apifyPermitsLeftNotReleased'] = psql_json(env, "select coalesce(json_agg(json_build_object('state', state, 'count', n)), '[]') "
                                                       "from (select state, count(*) n from pinpop.apify_run_permits where state <> 'RELEASED' group by 1) s;")
    summary['fakeProviderCalls'] = fake_call(env, 'GET', '/__perf/stats').get('counts')
    save(out / 'summary.json', summary)
    logs = compose(env, 'logs', '--no-color', '--timestamps', '--tail', '400', 'worker', check=False).stdout
    (out / 'worker-log-tail.txt').write_text('\n'.join(l for l in logs.splitlines() if 'extraction' in l or 'WARN' in l or 'ERROR' in l) + '\n')
    print(json.dumps({k: v for k, v in summary.items() if k not in ('fakeConfig', 'conditionSpec')}, ensure_ascii=False, indent=2))
    log('results:', out)
    for name in ('worker', 'fake-provider'):
        sh(['docker', 'rm', '-f', '%s-%s-1' % (PROJECT, name)], check=False)


def cmd_matrix(args):
    m = load_matrix()
    names = [n for n, c in m['conditions'].items() if c.get('phase') == args.phase and not c.get('placeholder')]
    if args.only:
        names = [n for n in names if n in args.only.split(',')]
    for name in names:
        cmd_run(argparse.Namespace(condition=name, workload=args.workload, reps=args.reps, cooldown=args.cooldown))


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest='cmd', required=True)
    b = sub.add_parser('build')
    b.add_argument('--base', help='runtime base image (default pinpop-backend:local-dev)')
    u = sub.add_parser('up')
    u.add_argument('--condition', required=True)
    d = sub.add_parser('down')
    d.add_argument('--volumes', action='store_true')
    r = sub.add_parser('run')
    r.add_argument('--condition', required=True)
    r.add_argument('--workload', required=True)
    r.add_argument('--reps', type=int)
    r.add_argument('--cooldown', type=float, default=5.0)
    mx = sub.add_parser('matrix')
    mx.add_argument('--phase', default='before')
    mx.add_argument('--workload', required=True)
    mx.add_argument('--only')
    mx.add_argument('--reps', type=int)
    mx.add_argument('--cooldown', type=float, default=5.0)
    cp = sub.add_parser('campaign')
    cp.add_argument('--plan', required=True)
    cp.add_argument('--limit', type=int, help='run only the first N runs of the order (smoke)')
    cp.add_argument('--resume', help='existing campaign folder; finished reps are skipped')
    cp.add_argument('--cooldown', type=float, default=5.0)
    cp.add_argument('--confirm-real-providers', action='store_true',
                    help='required for plans that call real (paid) providers')
    cr = sub.add_parser('crash')
    cr.add_argument('--condition', required=True)
    cr.add_argument('--n', type=int, default=40)
    cr.add_argument('--kill-after-completed', type=int, default=8)
    cr.add_argument('--downtime', type=float, default=10.0)
    cr.add_argument('--timeout', type=float, default=420.0)
    s = sub.add_parser('summarize')
    s.add_argument('run_dir')
    r.add_argument('--confirm-real-providers', action='store_true')
    u.add_argument('--confirm-real-providers', action='store_true')
    args = p.parse_args()
    global REAL_CONFIRMED
    REAL_CONFIRMED = bool(getattr(args, 'confirm_real_providers', False))
    STATE.mkdir(parents=True, exist_ok=True)
    {'build': cmd_build, 'up': cmd_up, 'down': cmd_down, 'run': cmd_run, 'matrix': cmd_matrix,
     'summarize': cmd_summarize, 'campaign': cmd_campaign, 'crash': cmd_crash}[args.cmd](args)


if __name__ == '__main__':
    main()
