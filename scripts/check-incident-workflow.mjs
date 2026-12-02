// Checks the six ICC workflow rules IN ServiceNow (D44, teacher's rule 3) by trying each forbidden move on a THROWAWAY incident
// through the Table API, as the integration user, and reading the answer. It WRITES to the instance: it creates one incident
// ("[icc-workflow-test]") assigned to the group Network_eicc and moves it around. Run it only with the owner's yes.
// Afterwards delete that incident by hand (the integration user cannot delete). It never prints a password.
//   node scripts/check-incident-workflow.mjs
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
const suffix = env.SERVICENOW_GROUP_SUFFIX || '_eicc';

let failed = 0;
const note = (ok, text) => { if (!ok) failed++; console.log((ok ? 'PASS ' : 'FAIL ') + text); };

async function call(method, path, body) {
  const res = await fetch(base + path, { method, headers: { Authorization: auth, Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null; try { json = JSON.parse(text); } catch { /* not json */ }
  return { status: res.status, json, message: json?.error ? `${json.error.message} ${json.error.detail ?? ''}` : '' };
}
const state = async (id) => (await call('GET', `/api/now/table/incident/${id}?sysparm_fields=state`)).json?.result?.state;
const refused = (r) => r.status >= 400 || /aborted by Business Rule/i.test(r.message);

const group = (await call('GET', `/api/now/table/sys_user_group?sysparm_query=name=Network${suffix}&sysparm_limit=1&sysparm_fields=sys_id`)).json?.result?.[0]?.sys_id;
const caller = (await call('GET', `/api/now/table/sys_user?sysparm_query=user_name=ananya@icc.com&sysparm_limit=1&sysparm_fields=sys_id`)).json?.result?.[0]?.sys_id;
const sai = (await call('GET', `/api/now/table/sys_user?sysparm_query=user_name=sai@icc.com&sysparm_limit=1&sysparm_fields=sys_id`)).json?.result?.[0]?.sys_id;
if (!group || !caller || !sai) { console.log(`Missing Network${suffix}, ananya or sai in ServiceNow.`); process.exit(1); }

const created = await call('POST', '/api/now/table/incident', { short_description: '[icc-workflow-test] safe to delete', description: 'Created by scripts/check-incident-workflow.mjs', caller_id: caller, assignment_group: group, impact: '3', urgency: '3', category: 'network' });
if (created.status !== 201) { console.log('could not create the test incident', created.status, created.message); process.exit(1); }
const id = created.json.result.sys_id;
console.log(`test incident ${created.json.result.number}\n`);

// 4. on hold needs a reason
await call('PATCH', `/api/now/table/incident/${id}`, { state: '2', assigned_to: sai });
let r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '3' });
note(refused(r) && (await state(id)) === '2', `On Hold without a reason is refused (${r.status}: ${r.message.slice(0, 90)})`);
r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '3', hold_reason: '4' });
note(!refused(r) && (await state(id)) === '3', 'On Hold with a reason is accepted');
await call('PATCH', `/api/now/table/incident/${id}`, { state: '2' });

// 5. resolve needs a close code and notes
r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '6' });
note(refused(r) && (await state(id)) === '2', `Resolve without a close code and notes is refused (${r.status}: ${r.message.slice(0, 90)})`);
r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '6', close_code: 'Solution provided', close_notes: 'workflow test' });
note(!refused(r) && (await state(id)) === '6', 'Resolve with a close code and notes is accepted');

// 3. reopen needs a comment
r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '2' });
note(refused(r) && (await state(id)) === '6', `Reopen without a comment is refused (${r.status}: ${r.message.slice(0, 90)})`);
r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '2', comments: '[workflow test] it came back' });
note(!refused(r) && (await state(id)) === '2', 'Reopen with a comment is accepted');

// 6. a new team gets the incident as New, unassigned
const other = (await call('GET', `/api/now/table/sys_user_group?sysparm_query=name=Database${suffix}&sysparm_limit=1&sysparm_fields=sys_id`)).json?.result?.[0]?.sys_id;
r = await call('PATCH', `/api/now/table/incident/${id}`, { assignment_group: other });
const after = (await call('GET', `/api/now/table/incident/${id}?sysparm_fields=state,assigned_to`)).json?.result;
note(!refused(r) && after?.state === '1' && !(after?.assigned_to?.value || after?.assigned_to), `Changing the group gives New and nobody assigned (state ${after?.state})`);

// 2. cancel only from New, In Progress, On Hold; 1. final afterwards
await call('PATCH', `/api/now/table/incident/${id}`, { state: '2', assigned_to: sai });
await call('PATCH', `/api/now/table/incident/${id}`, { state: '6', close_code: 'Solution provided', close_notes: 'workflow test' });
r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '8' });
note(refused(r) && (await state(id)) === '6', `Cancel of a Resolved incident is refused (${r.status}: ${r.message.slice(0, 90)})`);
await call('PATCH', `/api/now/table/incident/${id}`, { state: '7' });
note((await state(id)) === '7', 'Close of a Resolved incident is accepted');
r = await call('PATCH', `/api/now/table/incident/${id}`, { comments: '[workflow test] too late' });
note(refused(r), `A comment on a Closed incident is refused (${r.status}: ${r.message.slice(0, 90)})`);
r = await call('PATCH', `/api/now/table/incident/${id}`, { state: '2' });
note(refused(r) && (await state(id)) === '7', 'A Closed incident cannot be reopened');

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\n${failed} CHECK(S) FAILED`);
console.log(`Delete the test incident ${created.json.result.number} by hand in ServiceNow.`);
process.exit(failed === 0 ? 0 : 1);
