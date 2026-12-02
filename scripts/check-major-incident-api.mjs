// Checks the Scripted REST API "ICC Major Incident Actions" IN ServiceNow (Phase E, D48, teacher's rule 3) on a THROWAWAY incident.
// It WRITES to the instance: it makes one incident ("[icc-major-api-test]") and declares it a major incident.
// Run it only after servicenow/create-major-incident-api.js has been run, and only with the owner's yes. It never prints a password.
//   node scripts/check-major-incident-api.mjs                         (tries /api/2261903/icc_major_incident first: the path of this instance)
//   node scripts/check-major-incident-api.mjs --path=/api/<ns>/icc_major_incident
// Afterwards close or delete the throwaway incident by hand (the integration user cannot delete): its number is printed.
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
const read = async (id) => (await call('GET', `/api/now/table/incident/${id}?sysparm_fields=number,major_incident_state,business_impact,proposed_by,proposed_on,state&sysparm_display_value=false`)).result;

const caller = await lookup('sys_user', 'user_name=ananya@icc.com');
const group = await lookup('sys_user_group', `name=Network${suffix}`);
const proposer = await lookup('sys_user', 'user_name=sai@icc.com');
if (!caller || !group) { console.log('Missing ananya or the group Network' + suffix + ' in ServiceNow.'); process.exit(1); }

const made = await call('POST', '/api/now/table/incident', { short_description: '[icc-major-api-test] throwaway incident', description: 'Created by scripts/check-major-incident-api.mjs. Safe to delete.', caller_id: caller, assignment_group: group, impact: '1', urgency: '1', category: 'network' });
if (made.status !== 201) { console.log('could not create an incident:', made.status, made.message); process.exit(1); }
const inc = { id: made.result.sys_id, number: made.result.number };
console.log(`throwaway incident ${inc.number}\n`);

const candidates = given ? [given] : ['/api/2261903/icc_major_incident', '/api/global/icc_major_incident', '/api/now/icc_major_incident', '/api/icc_major_incident'];
let api = null;
for (const c of candidates) {
  const r = await call('POST', `${c}/nosuchincident/declare`, { business_impact: 'x' });
  if (r.status === 404 && /no incident/i.test(r.message)) { api = c; break; }
  console.log(`   not at ${c} (HTTP ${r.status}${r.message ? ': ' + r.message.slice(0, 80) : ''})`);
}
if (!api) { console.log('\nFAIL the API was not found. Run servicenow/create-major-incident-api.js first, then pass --path=<the path it printed>.'); process.exit(1); }
console.log(`API found at ${api}\n`);

let r = await call('POST', `${api}/${inc.id}/declare`, {});
note(r.status === 400, `declare without a business impact is refused: ${r.status} ${r.message.slice(0, 70)}`);
note((await read(inc.id)).major_incident_state === '', 'and the incident is still not a major incident');

r = await call('POST', `${api}/${inc.id}/declare`, { business_impact: 'Building B has no network', proposed_by: proposer });
note(r.status === 200 && r.result?.major_incident_state === 'accepted', `declare: HTTP ${r.status}, state ${r.result?.major_incident_state}${r.message ? ', ServiceNow said: ' + r.message : ''}`);
const after = await read(inc.id);
note(after?.major_incident_state === 'accepted', `the Table API reads it back: major_incident_state = ${after?.major_incident_state}`);
note(after?.business_impact === 'Building B has no network', `the business impact is stored: "${after?.business_impact}"`);
note(!!after?.proposed_on, `proposed on: ${after?.proposed_on}`);
note(!!proposer && (after?.proposed_by?.value ?? after?.proposed_by) === proposer, 'the proposer is stored');

r = await call('POST', `${api}/${inc.id}/declare`, { business_impact: 'again' });
note(r.status === 409, `declaring it twice is refused: ${r.status} ${r.message.slice(0, 70)}`);

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\n${failed} CHECK(S) FAILED`);
console.log(`Close or delete by hand in ServiceNow: the incident ${inc.number}.`);
process.exit(failed === 0 ? 0 : 1);
