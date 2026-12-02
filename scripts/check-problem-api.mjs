// Checks the Scripted REST API "ICC Problem Actions" IN ServiceNow (D44, teacher's rule 3) on THROWAWAY records.
// It WRITES to the instance: it makes three problems ("[icc-problem-api-test]") and one incident, and presses buttons on them.
// Run it only after servicenow/create-problem-api.js has been run, and only with the owner's yes. It never prints a password.
//   node scripts/check-problem-api.mjs                          (tries /api/2261903/icc_problem first: the path of this instance, printed by create-problem-api.js)
//   node scripts/check-problem-api.mjs --path=/api/<ns>/icc_problem   (the path that create-problem-api.js printed)
// Afterwards delete the throwaway problems and the incident by hand (the integration user cannot delete): their numbers are printed.
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const env = {};
for (const line of readFileSync(join(root, '.env'), 'utf8').split(/\r?\n/)) {
  const m = line.match(/^\s*([A-Z_]+)=(.*)$/);
  if (m) env[m[1]] = m[2].trim().replace(/^["']|["']$/g, '');
}
if (!env.SERVICENOW_URL || !env.SERVICENOW_USER || !env.SERVICENOW_PASSWORD) { console.log('Put the SERVICENOW_* values in .env first.'); process.exit(1); }
const base = env.SERVICENOW_URL.replace(/\/+$/, '');
const auth = 'Basic ' + Buffer.from(`${env.SERVICENOW_USER}:${env.SERVICENOW_PASSWORD}`).toString('base64');
const suffix = env.SERVICENOW_GROUP_SUFFIX || '';
const given = (process.argv.find((a) => a.startsWith('--path=')) || '').slice(7);

let failed = 0;
const note = (ok, text) => { if (!ok) failed++; console.log((ok ? 'PASS ' : 'FAIL ') + text); };

async function call(method, path, body) {
  const res = await fetch(base + path, { method, headers: { Authorization: auth, Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null; try { json = JSON.parse(text); } catch { /* not json */ }
  return { status: res.status, json, result: json?.result, message: json?.error ? `${json.error.message} ${json.error.detail ?? ''}`.replace(/\s+/g, ' ').trim() : '' };
}
const lookup = async (table, query) => (await call('GET', `/api/now/table/${table}?sysparm_query=${encodeURIComponent(query)}&sysparm_limit=1&sysparm_fields=sys_id`)).result?.[0]?.sys_id;
const field = async (table, id, name) => (await call('GET', `/api/now/table/${table}/${id}?sysparm_fields=${name}`)).result?.[name];

const sai = await lookup('sys_user', 'user_name=sai@icc.com');
const caller = await lookup('sys_user', 'user_name=ananya@icc.com');
const group = await lookup('sys_user_group', `name=Network${suffix}`);
if (!sai || !caller || !group) { console.log('Missing sai, ananya or the group Network' + suffix + ' in ServiceNow.'); process.exit(1); }

async function newProblem(title) {
  const r = await call('POST', '/api/now/table/problem', { short_description: `[icc-problem-api-test] ${title}`, description: 'Created by scripts/check-problem-api.mjs. Safe to delete.', impact: '3', urgency: '3' });
  if (r.status !== 201) { console.log('could not create a problem:', r.status, r.message); process.exit(1); }
  return { id: r.result.sys_id, number: r.result.number };
}

const p1 = await newProblem('main');
console.log(`throwaway problem ${p1.number} (state ${await field('problem', p1.id, 'state')})\n`);

// ---- find the API
const candidates = given ? [given] : ['/api/2261903/icc_problem', '/api/global/icc_problem', '/api/now/icc_problem', '/api/x_icc/icc_problem', '/api/icc_problem'];
let api = null;
for (const c of candidates) {
  const r = await call('GET', `${c}/${p1.id}/actions`);
  if (r.status === 200) { api = c; break; }
  console.log(`   not at ${c} (HTTP ${r.status}${r.message ? ': ' + r.message.slice(0, 80) : ''})`);
}
if (!api) { console.log('\nFAIL the API was not found. Run servicenow/create-problem-api.js first, then pass --path=<the path it printed>.'); process.exit(1); }
console.log(`API found at ${api}\n`);
const actions = (id) => call('GET', `${api}/${id}/actions`);
const press = (id, action, body = {}) => call('POST', `${api}/${id}/${action}`, body);

// ---- the six steps and the refusals on the first problem
let r = await actions(p1.id);
note(r.result?.state === '101' && JSON.stringify(r.result.actions) === '["ASSESS"]', `a new problem offers ASSESS only (${JSON.stringify(r.result)})`);
r = await press(p1.id, 'ASSESS');
note(r.status === 409 && (await field('problem', p1.id, 'state')) === '101', `ASSESS without an assignee is refused: ${r.status} ${r.message.slice(0, 70)}`);
r = await press(p1.id, 'CONFIRM');
note(r.status === 409, `CONFIRM from New is refused: ${r.status} ${r.message.slice(0, 80)}`);
r = await press(p1.id, 'ASSESS', { assigned_to: sai });
note(r.status === 200 && r.result?.state === '102', `ASSESS with an assignee: ${r.status} state ${r.result?.state}`);
note((await field('problem', p1.id, 'state')) === '102', 'the Table API reads the new state, Assess (102): the button really moved it');
r = await press(p1.id, 'CONFIRM');
note(r.status === 200 && r.result?.state === '103', `CONFIRM: state ${r.result?.state}`);
r = await press(p1.id, 'FIX', { cause_notes: 'Memory leak in the order service' });
note(r.status === 400, `FIX without fix notes is refused: ${r.status} ${r.message.slice(0, 60)}`);
r = await press(p1.id, 'FIX', { cause_notes: 'Memory leak in the order service', fix_notes: 'Restart nightly until patched', workaround: 'Restart by hand' });
note(r.status === 200 && r.result?.state === '104', `FIX with both notes: state ${r.result?.state}`);
note((await field('problem', p1.id, 'fix_notes')) === 'Restart nightly until patched', 'the notes were saved');
r = await press(p1.id, 'RESOLVE');
note(r.status === 200 && r.result?.state === '106' && r.result?.resolution_code === 'fix_applied', `RESOLVE: state ${r.result?.state}, code ${r.result?.resolution_code}`);
r = await press(p1.id, 'COMPLETE');
note(r.status === 200 && r.result?.state === '107', `COMPLETE: state ${r.result?.state}`);
r = await press(p1.id, 'RE_ANALYZE');
note(r.status === 200 && r.result?.state === '103', `RE_ANALYZE from Closed: state ${r.result?.state}`);
note(String(await field('problem', p1.id, 'reopen_count')) === '1' && !(await field('problem', p1.id, 'resolution_code')), 'the ending was undone (resolution code gone) and the reopen count is 1');
note((await field('problem', p1.id, 'fix_notes')) === 'Restart nightly until patched', 'the notes were kept');

// ---- accept the risk (needs cause notes and a risk accepted reason)
r = await press(p1.id, 'ACCEPT_RISK', { close_notes: 'Accepted by the check' });
note(r.status === 200 && r.result?.state === '107' && r.result?.resolution_code === 'risk_accepted', `ACCEPT_RISK with a reason (the cause notes are already on the problem): ${r.status} state ${r.result?.state}${r.message ? ' ' + r.message : ''}`);

// ---- a duplicate
const p2 = await newProblem('duplicate');
await press(p2.id, 'ASSESS', { assigned_to: sai });
r = await press(p2.id, 'MARK_DUPLICATE', { duplicate_of: p2.id });
note(r.status === 400, `MARK_DUPLICATE of itself is refused: ${r.status}`);
r = await press(p2.id, 'MARK_DUPLICATE', { duplicate_of: p1.id });
note(r.status === 200 && r.result?.state === '107' && r.result?.resolution_code === 'duplicate', `MARK_DUPLICATE: state ${r.result?.state}, code ${r.result?.resolution_code}`);
const dupOf = await field('problem', p2.id, 'duplicate_of');
note(!!dupOf && (dupOf.value ?? dupOf) === p1.id, 'duplicate_of points to the original');

// ---- cancel needs a reason (ServiceNow's data policy), and closes the problem with it
const p3 = await newProblem('cancel');
await press(p3.id, 'ASSESS', { assigned_to: sai });
r = await press(p3.id, 'CANCEL');
note(r.status === 400, `CANCEL without a canceled reason is refused: ${r.status} ${r.message.slice(0, 60)}`);
r = await press(p3.id, 'CANCEL', { close_notes: 'Cancelled by the check: not needed' });
note(r.status === 200 && r.result?.state === '107', `CANCEL closes ${p3.number}: HTTP ${r.status}, state ${r.result?.state}${r.message ? ', ServiceNow said: ' + r.message : ''}`);

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\n${failed} CHECK(S) FAILED`);
console.log(`Delete by hand in ServiceNow: ${p1.number}, ${p2.number}, ${p3.number}.`);
process.exit(failed === 0 ? 0 : 1);
