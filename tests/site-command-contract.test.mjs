// Regression guard for the site-level AI command routing contract.
// It runs in CI without MySQL/DeepSeek and keeps the shared registry, server
// plan flags, browser confirmation policy and page action hosts in sync.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const service = read('src/main/java/cn/qingxiu/service/SiteCommandService.java');
const runtime = read('src/main/webapp/assets/js/site-commands.js');

const routes = [...service.matchAll(/new RouteMeta\("([^"]+)",\s*"([^"]+)"/g)]
  .map(([, name, routePath]) => ({name, path: routePath}));
const actions = [...service.matchAll(/new ActionDef\("([^"]+)",\s*"([^"]+)",\s*(true|false),\s*(true|false)/g)]
  .map(([, type, route, confirmation, requiresAuth]) => ({
    type, route, requiresConfirmation: confirmation === 'true', requiresAuth: requiresAuth === 'true'
  }));
const setValues = name => {
  const match = runtime.match(new RegExp(`const ${name} = new Set\\(\\[([\\s\\S]*?)\\]\\)`));
  return [...(match?.[1] || '').matchAll(/'([^']+)'/g)].map(item => item[1]).sort();
};

const expectedActions = [
  'catalog.open_quick_view',
  'pattern.open_reference',
  'community.set_filter',
  'assistant.new_chat',
  'insights.focus_chart',
  'studio.apply_proposal',
  'studio.switch_view',
  'studio.undo',
  'studio.redo',
  'studio.save_design',
  'studio.export_png',
  'studio.export_json',
  'studio.print_papercraft',
  'studio.arrange',
  'works.publish',
  'works.unpublish',
  'works.delete',
  'works.restore_version',
  'community.comment',
  'community.set_like',
  'community.delete_comment',
  'account.open_settings',
  'account.set_notification'
];
const expectedRoutes = ['home', 'catalog', 'pattern', 'plate', 'studio', 'works', 'account', 'community', 'insights', 'assistant'];
const hostModules = {
  catalog: 'quick-view.js',
  pattern: 'pattern.js',
  community: 'community.js',
  assistant: 'assistant.js',
  insights: 'insights.js',
  studio: 'studio.js',
  works: 'editor-page.js',
  account: 'account.js'
};

test('server registry is the single route/action whitelist (10 routes, 23 actions)', () => {
  assert.deepEqual(routes.map(item => item.name).sort(), [...expectedRoutes].sort());
  assert.deepEqual(actions.map(item => item.type).sort(), [...expectedActions].sort());
  assert.equal(new Set(actions.map(item => item.type)).size, actions.length, 'action types must be unique');
  assert.equal(new Set(routes.map(item => item.name)).size, routes.length, 'route names must be unique');
  for (const action of actions) {
    assert.ok(routes.some(route => route.name === action.route), `${action.type} targets unknown route ${action.route}`);
  }
});

test('server confirmation/auth policy matches the browser runtime confirmation policy', () => {
  const serverConfirm = actions.filter(item => item.requiresConfirmation).map(item => item.type).sort();
  assert.deepEqual(setValues('CONFIRM_REQUIRED_ACTIONS'), serverConfirm);
  assert.deepEqual(serverConfirm, [
    'community.comment', 'community.delete_comment', 'studio.apply_proposal', 'studio.arrange',
    'studio.save_design', 'works.delete', 'works.publish', 'works.restore_version', 'works.unpublish'
  ]);
  assert.deepEqual(setValues('DESTRUCTIVE_ACTIONS'), ['community.delete_comment', 'works.delete']);
  const serverAuth = actions.filter(item => item.requiresAuth).map(item => item.type).sort();
  assert.deepEqual(serverAuth, [
    'account.open_settings', 'account.set_notification', 'community.delete_comment',
    'works.delete', 'works.publish', 'works.restore_version', 'works.unpublish'
  ]);
});

test('every action has a registered handler in the target page module', () => {
  for (const action of actions) {
    const moduleName = hostModules[action.route];
    assert.ok(moduleName, `route ${action.route} has actions but no page host mapping`);
    const source = read(`src/main/webapp/assets/js/${moduleName}`);
    assert.ok(source.includes(`registerPageActions('${action.route}'`), `${moduleName} must register route ${action.route}`);
    assert.ok(source.includes(`'${action.type}'`), `${moduleName} must handle ${action.type}`);
  }
  // Routes without page actions only navigate; they need no action host.
  for (const route of routes.filter(item => !actions.some(action => action.route === item.name))) {
    assert.ok(!Object.hasOwn(hostModules, route.name), `route ${route.name} unexpectedly declares an action host`);
  }
});

test('all AI entries use handleAgentPlan and page runtime initializes after page mount', () => {
  for (const file of ['ai-widget.js', 'assistant.js', 'studio-ai.js']) {
    const source = read(`src/main/webapp/assets/js/${file}`);
    assert.ok(/handleAgentPlan/.test(source), `${file} must call handleAgentPlan`);
    assert.ok(/from '\.\/site-commands\.js\?v=/.test(source), `${file} must import the shared site-commands runtime`);
  }
  const site = read('src/main/webapp/assets/js/site.js');
  assert.ok(site.indexOf('mountEditorPage') < site.indexOf('await initSiteCommands()'), 'pending cross-page plans must run after page modules mount');
  assert.ok(/function resolveHandler|pageActions\.get/.test(runtime), 'runtime must resolve only registered page handlers');
  assert.ok(/agent\/plans\/\$\{encodeURIComponent\(planId\)\}\/claim/.test(runtime), 'runtime must claim plans on the server');
  assert.ok(/agent\/plans\/\$\{encodeURIComponent\(planId\)\}\/result/.test(runtime), 'runtime must report terminal results');
});

test('Node tools, Java plan APIs and storage migration stay wired together', () => {
  const server = read('ai-service/src/server.mjs');
  for (const fragment of ['name: "get_site_capabilities"', 'name: "submit_site_plan"', 'name: "submit_answer"', '"site-capabilities"', '"site-plan"']) {
    assert.ok(server.includes(fragment), `ai-service missing ${fragment}`);
  }
  for (const fragment of ['studio.print_papercraft', 'studio.export_json', 'studio.arrange', 'CLEAR_CANVAS']) {
    assert.ok(server.includes(fragment), `ai-service prompt missing ${fragment}`);
  }
  assert.ok(!server.includes('studio.preview_papercraft'), 'papercraft no longer exposes a separate preview dialog action');
  assert.ok(!/name: "navigate_page"/.test(server), 'legacy navigate_page must stay removed');
  const tools = read('src/main/java/cn/qingxiu/web/AgentToolServlet.java');
  assert.ok(tools.includes('site-capabilities') && tools.includes('site-plan'), 'internal plan tools must stay exposed');
  const planServlet = read('src/main/java/cn/qingxiu/web/SiteCommandPlanServlet.java');
  assert.ok(planServlet.includes('claim') && planServlet.includes('result'), 'public plan claim/result endpoints must stay exposed');
  assert.ok(read('database/018_site_command_plan.sql').includes('ai_site_command_plan'), 'plan storage migration must exist');
});
