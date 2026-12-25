// Guards for the review remediation architecture findings (F2/F3/F4/F6/F8/F10/F11/F12/F13/F15/F19).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const api = read('src/main/java/cn/qingxiu/web/ApiServlet.java');
const agentTool = read('src/main/java/cn/qingxiu/web/AgentToolServlet.java');
const page = read('src/main/java/cn/qingxiu/web/PageServlet.java');
const agent = read('src/main/java/cn/qingxiu/web/AgentServlet.java');
const work = read('src/main/java/cn/qingxiu/service/WorkService.java');
const account = read('src/main/java/cn/qingxiu/service/AccountDeletionService.java');
const accountRepo = read('src/main/java/cn/qingxiu/repository/AccountRepository.java');
const auth = read('src/main/java/cn/qingxiu/service/AuthService.java');
const authRepo = read('src/main/java/cn/qingxiu/repository/AuthRepository.java');
const authServlet = read('src/main/java/cn/qingxiu/web/AuthServlet.java');
const guestIdentity = read('src/main/java/cn/qingxiu/service/GuestIdentityService.java');
const guestTrial = read('src/main/java/cn/qingxiu/service/GuestTrialService.java');
const remember = read('src/main/java/cn/qingxiu/service/RememberService.java');
const ipPolicy = read('src/main/java/cn/qingxiu/service/ClientIpPolicy.java');
const recognition = read('src/main/java/cn/qingxiu/service/PatternRecognitionService.java');
const card = read('src/main/java/cn/qingxiu/service/RecognitionCardRenderer.java');
const catalog = read('src/main/java/cn/qingxiu/service/CatalogService.java');

test('F4 legacy /api/ai/explain no longer calls DeepSeek from the Servlet', () => {
  assert.doesNotMatch(api, /\/chat\/completions|HttpClient|aiSlots|DEEPSEEK_BASE_URL/, 'direct model call must be gone');
  assert.match(api, /AI_LEGACY_REMOVED/, 'legacy endpoint must return an explicit removal code');
  assert.match(api, /send\(res, 410,/, 'legacy endpoint must answer 410 Gone');
});

test('F2/F3/F15 Services read one curated catalog and Servlets no longer run catalog SQL', () => {
  assert.doesNotMatch(api, /FROM pattern|FROM heritage_project|prepareStatement/, 'API must not query the pattern tables');
  assert.match(api, /catalogPayload\(\)/, 'API catalog must be the shared DTO');
  assert.doesNotMatch(agentTool, /H05|CC BY-NC 3\.0|prepareStatement/, 'Agent tools must not hardcode H05/license or SQL');
  assert.match(agentTool, /catalog\.sourcesFor\(entry\)/, 'Agent provenance must come from the catalog repository');
  assert.match(agentTool, /findIdOrAsset\(/, 'Agent lookup must use the shared catalog');
  assert.doesNotMatch(page, /prepareStatement|Db\.connection|GuestIdentityService/, 'page routing must use repositories/adapters');
  assert.match(catalog, /CuratedCatalogRepository/, 'catalog loader must be a repository adapter');
  assert.doesNotMatch(catalog, /prepareStatement/, 'catalog service must not contain SQL');
  assert.match(catalog, /itemPayload\(CatalogEntry entry\)/, 'REST/Agent DTO must be built from the shared entry type');
});

test('F6 first-admin registration is transactional and serialized with a database lock', () => {
  assert.match(authRepo, /GET_LOCK\('qingxiu_first_admin'/, 'bootstrap lock must be acquired');
  assert.match(auth, /setAutoCommit\(false\)/, 'count and insert must share one transaction');
  assert.match(auth, /con\.commit\(\)/, 'successful registration must commit explicitly');
  assert.match(authRepo, /SELECT COUNT\(\*\) FROM app_user WHERE deleted_at IS NULL/, 'first-account check must be inside the lock');
  assert.match(auth, /AuthRepository\.acquireBootstrapLock\(con\)/, 'service must acquire the repository lock');
  assert.match(auth, /AuthRepository\.insertUser\(con,/, 'service must delegate account insert to repository');
});

test('F5/F8/F9 work restore/delete/list paths use shared validation and repositories', () => {
  assert.match(work, /restore\(long userId, long workId, long versionId, int expectedRevision, Set<String> allowedAssets\)/,
    'restore must receive the current allowed assets');
  assert.match(work, /sanitizeDesign\(snapshot, allowedAssets\)/, 'restore must re-run sanitizeDesign');
  assert.match(work, /历史版本包含已移出当前目录的素材/, 'restore must explain archived assets');
  assert.match(work, /WorkRepository\.list\(con, userId, 100\)/, 'list must use the batch repository');
  assert.match(work, /WorkRepository\.deleteWorkDependents\(con, workId\)/, 'delete must use FK-safe helper');
  assert.match(account, /AccountRepository\.deleteAccountData\(con, userId\)/, 'account deletion must delegate to repository');
  assert.match(accountRepo, /WorkRepository\.deleteWorkDependents\(con, workId\)/, 'account repository must use FK-safe helper');
  assert.doesNotMatch(account, /DELETE FROM work_version WHERE work_id=\?/, 'account deletion must not delete versions directly');
});

test('F10 agent executor is bounded and prune cancels work', () => {
  assert.doesNotMatch(agent, /Executors\.newFixedThreadPool/, 'unbounded fixed pool queue must be gone');
  assert.match(agent, /new BoundedExecutor\(2, RUN_QUEUE_CAPACITY/, 'agent run pool must be bounded');
  assert.match(agent, /RUN_QUEUE_CAPACITY = 64/, 'queue capacity must be explicit');
  assert.match(agent, /cancelInternal\(run,/, 'cancel/prune must share cancellation semantics');
  assert.match(agent, /queueStats\(\)/, 'queue metrics must be exposed');
  assert.match(agent, /GuestTrialService\.release\(guestHash\)/, 'rejected guest runs must release the trial');
});

test('F11 login failures are bounded and F12 identity trusts only controlled proxies', () => {
  assert.match(authServlet, /new LoginAttemptGuard\(\)/, 'AuthServlet must use the bounded guard');
  assert.match(authServlet, /RequestIdentity\.clientIp\(req\)/, 'login buckets must use the resolved client IP');
  assert.doesNotMatch(guestIdentity, /jakarta\.servlet/, 'guest identity service must not depend on Servlet API');
  assert.doesNotMatch(guestTrial, /jakarta\.servlet/, 'guest trial service must not depend on Servlet API');
  assert.doesNotMatch(remember, /jakarta\.servlet/, 'remember token service must not depend on Servlet API');
  assert.match(read('src/main/java/cn/qingxiu/web/RememberSession.java'), /RememberService\.validate\(raw\)/,
    'cookie/session restoration must live in a web adapter');
  assert.match(ipPolicy, /DEFAULT_TRUSTED_PROXIES = "127\.0\.0\.1\/32,::1\/128"/, 'default trust must be loopback only');
  assert.match(authServlet, /LoginAttemptGuard/, 'AuthServlet must use the guard');
});

test('F13/F19 recognition diagnostics are real and cache is versioned', () => {
  assert.match(recognition, /public static Diagnostics diagnostics\(\)/, 'diagnostics must be exposed');
  assert.match(recognition, /public static String engineLabel\(\)/, 'engine label must follow loaded model');
  assert.match(recognition, /catalogVersion\(assets\)/, 'index cache must be keyed by catalog content');
  assert.match(recognition, /invalidateIndex\(\)/, 'index invalidation entry must exist');
  assert.match(recognition, /Recognition index skipped/, 'index failures must be logged');
  assert.match(recognition, /missing-fallback|invalid-fallback/, 'model fallback states must be distinguished');
  assert.match(api, /PatternRecognitionService\.diagnosticsPayload\(\)/, 'health/recognize must expose diagnostics');
  assert.match(api, /"agentQueue", AgentServlet\.queueStats\(\)/, 'health must expose queue metrics');
});

test('F20 EXACT partial hint no longer depends on a stricter local predicate', () => {
  assert.doesNotMatch(recognition, /v\.inliers\(\) >= 8 \|\| support >= 12/, 'old stricter localExact condition must be gone');
  assert.doesNotMatch(card, /!\"local\"\.equals\(evidence\.get\("matchMode"\)\)/, 'hint must not be gated by matchMode');
});
