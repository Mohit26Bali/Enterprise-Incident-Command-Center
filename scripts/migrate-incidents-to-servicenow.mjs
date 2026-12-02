// ONE-OFF MIGRATION (phase C, step C7, D44): moves the local incidents of ICC into ServiceNow, so that from now on the incident lives there.
//
//   node scripts/migrate-incidents-to-servicenow.mjs            DRY RUN: reads MySQL and ServiceNow, prints the plan, writes NOTHING
//   node scripts/migrate-incidents-to-servicenow.mjs --apply    does it
//   add  --only=1,2,4   to migrate only some local ids
//
// For each local incident it
//   1. creates the incident in ServiceNow (caller, assignment group = team + the _eicc suffix, category, impact, urgency, opened time),
//   2. writes its comments and work notes as "[Author] text" (ServiceNow dates them with the time of the migration),
//   3. walks it to its state one step at a time, the way ServiceNow wants it (assignee, hold reason, close code and notes on the way),
//   4. gives it the correlation id icc-incident-<id> (the same one the old sync uses, so a later sync updates it and never duplicates it),
//   5. keeps the link in the table incident_ref under the OLD id, so every link (major incidents, problems, audit) stays valid,
//   6. marks the local row SYNCED with ServiceNow's number.
// It is safe to run again: an incident that is already in ServiceNow (found by the correlation id) is not created twice.
// It is a one-off tool of the owner: it reads people and teams from the Assignment schema with SQL, which a service must never do (hard rule 4).
// It never prints a password. Settings come from the project's .env (DB_USER, DB_PASSWORD, SERVICENOW_*, SERVICENOW_GROUP_SUFFIX).
import { readFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const apply = process.argv.includes('--apply');
const only = (process.argv.find((a) => a.startsWith('--only=')) || '').slice(7).split(',').filter(Boolean).map(Number);

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const env = {};
for (const line of readFileSync(join(root, '.env'), 'utf8').split(/\r?\n/)) {
  const m = line.match(/^\s*([A-Z_]+)=(.*)$/);
  if (m) env[m[1]] = m[2].trim().replace(/^["']|["']$/g, '');
}
for (const key of ['DB_USER', 'DB_PASSWORD', 'SERVICENOW_URL', 'SERVICENOW_USER', 'SERVICENOW_PASSWORD']) {
  if (!env[key]) { console.log(`Put ${key} in .env first.`); process.exit(1); }
}
const suffix = env.SERVICENOW_GROUP_SUFFIX || '';
const base = env.SERVICENOW_URL.replace(/\/+$/, '');
const auth = 'Basic ' + Buffer.from(`${env.SERVICENOW_USER}:${env.SERVICENOW_PASSWORD}`).toString('base64');
const MYSQL = env.MYSQL_BIN || 'C:/Program Files/MySQL/MySQL Server 8.4/bin/mysql.exe';

// ---------------------------------------------------------------- the translations (the same as libs/servicenow-client, mapping/*)
const CATEGORY = { Hardware: 'hardware', Software: 'software', Network: 'network', Database: 'database', Access: 'password_reset', Other: 'inquiry' };
const SUBCATEGORY_SPECIAL = { 'Operating System': 'os', 'MS SQL Server': 'sql server' };
const STATE = { NEW: '1', IN_PROGRESS: '2', ON_HOLD: '3', RESOLVED: '6', CLOSED: '7', CANCELLED: '8' };
const HOLD = { AWAITING_CALLER: '1', AWAITING_PROBLEM: '3', AWAITING_VENDOR: '4', AWAITING_CHANGE: '5' };
const CLOSE_CODES = ['Duplicate', 'Known error', 'No resolution provided', 'Resolved by caller', 'Resolved by change', 'Resolved by problem',
  'Resolved by request', 'Solution provided', 'Workaround provided', 'User error'];

/** The steps ServiceNow needs from the state it is in to the one we want (its state numbers). Same as ServiceNowIncidentStore.hops. */
function hops(current, target) {
  if (current === target) return [];
  switch (target) {
    case '8': return ['8'];
    case '7': return current === '6' ? ['7'] : current === '1' || current === '3' ? ['2', '6', '7'] : ['6', '7'];
    case '6': return current === '1' || current === '3' ? ['2', '6'] : ['6'];
    case '3': return current === '1' ? ['2', '3'] : ['3'];
    default: return [target];
  }
}

// ---------------------------------------------------------------- MySQL (the mysql command line, the password only in its environment)
function sql(text) {
  const r = spawnSync(MYSQL, ['-u', env.DB_USER, '-N', '-B', '--raw', '-e', text], { env: { ...process.env, MYSQL_PWD: env.DB_PASSWORD }, encoding: 'utf8', maxBuffer: 20 * 1024 * 1024 });
  if (r.status !== 0) { console.log('MySQL said:', (r.stderr || '').split('\n').filter((l) => !/Using a password/.test(l)).join(' ').trim()); process.exit(1); }
  return r.stdout.trim();
}
const rows = (text) => (text ? text.split('\n').map((l) => JSON.parse(l)) : []);

// ---------------------------------------------------------------- ServiceNow (the Table API, as the integration user)
async function sn(method, path, body) {
  const res = await fetch(base + path, { method, headers: { Authorization: auth, Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null; try { json = JSON.parse(text); } catch { /* not json */ }
  if (!res.ok) {
    const e = json?.error;
    throw new Error(`ServiceNow ${res.status}: ${e ? `${e.message} ${e.detail ?? ''}`.replace(/\s+/g, ' ').slice(0, 260) : text.slice(0, 200)}`);
  }
  return json?.result;
}
const q = encodeURIComponent;
const idCache = new Map();
async function lookupId(table, field, value) {
  const key = `${table}|${field}|${value}`;
  if (!idCache.has(key)) {
    const r = await sn('GET', `/api/now/table/${table}?sysparm_query=${q(field + '=' + value)}&sysparm_limit=1&sysparm_fields=sys_id`);
    idCache.set(key, r?.[0]?.sys_id ?? null);
  }
  return idCache.get(key);
}

// ---------------------------------------------------------------- read the local incidents
const where = only.length ? `AND i.id IN (${only.join(',')})` : '';
const incidents = rows(sql(`
  SELECT JSON_OBJECT('id', i.id, 'number', i.number, 'title', i.short_description, 'description', i.description, 'category', i.category,
    'subcategory', i.subcategory, 'impact', i.impact, 'urgency', i.urgency, 'priority', i.priority, 'state', i.state, 'hold', i.hold_reason,
    'code', i.resolution_code, 'notes', i.resolution_notes, 'majorIncidentId', i.major_incident_id,
    'created', DATE_FORMAT(i.created_at, '%Y-%m-%dT%H:%i:%s'),
    'reporterEmail', r.email, 'assigneeEmail', a.email, 'team', t.name, 'externalId', i.external_id)
  FROM icc_incident.incident i
  LEFT JOIN icc_assignment.app_user r ON r.id = i.reporter_id
  LEFT JOIN icc_assignment.app_user a ON a.id = i.assigned_to_id
  LEFT JOIN icc_assignment.team t ON t.id = i.assigned_team_id
  WHERE 1=1 ${where} ORDER BY i.id`));
const comments = rows(sql(`
  SELECT JSON_OBJECT('incidentId', c.incident_id, 'type', c.type, 'body', c.body, 'author', u.full_name, 'created', DATE_FORMAT(c.created_at, '%Y-%m-%dT%H:%i:%s'))
  FROM icc_incident.incident_comment c LEFT JOIN icc_assignment.app_user u ON u.id = c.author_id
  ORDER BY c.incident_id, c.id`));

console.log(apply ? '== APPLY: writing to ServiceNow and MySQL ==' : '== DRY RUN: nothing is written ==');
console.log(`local incidents: ${incidents.length}, comments: ${comments.length}, group suffix: "${suffix}"\n`);

// ---------------------------------------------------------------- check everything first
let problems = 0;
const bad = (id, text) => { problems++; console.log(`  PROBLEM  incident ${id}: ${text}`); };
const plan = [];
for (const i of incidents) {
  const correlation = `icc-incident-${i.id}`;
  const group = i.team ? i.team + suffix : null;
  const existing = (await sn('GET', `/api/now/table/incident?sysparm_query=${q('correlation_id=' + correlation)}&sysparm_limit=1&sysparm_fields=sys_id,number,state`))[0] ?? null;
  const mine = comments.filter((c) => c.incidentId === i.id);

  if (!CATEGORY[i.category]) bad(i.id, `category "${i.category}" has no ServiceNow category`);
  if (!STATE[i.state]) bad(i.id, `state ${i.state} is not one of ours`);
  if (!i.reporterEmail || !(await lookupId('sys_user', 'email', i.reporterEmail))) bad(i.id, `reporter ${i.reporterEmail} is not a user in ServiceNow`);
  if (i.assigneeEmail && !(await lookupId('sys_user', 'email', i.assigneeEmail))) bad(i.id, `assignee ${i.assigneeEmail} is not a user in ServiceNow`);
  if (!group || !(await lookupId('sys_user_group', 'name', group))) bad(i.id, `group "${group}" is not in ServiceNow (run servicenow/create-eicc-groups.js)`);
  if (['RESOLVED', 'CLOSED'].includes(i.state)) {
    if (!CLOSE_CODES.includes(i.code)) bad(i.id, `resolution code "${i.code}" is not one of the ten of ServiceNow`);
    if (!i.notes) bad(i.id, 'a resolved or closed incident needs resolution notes');
  }
  if (i.state === 'ON_HOLD' && !HOLD[i.hold]) bad(i.id, 'an incident on hold needs a hold reason');
  if (i.state !== 'NEW' && i.state !== 'CANCELLED' && !i.assigneeEmail) bad(i.id, 'an incident in work needs an assignee');
  for (const c of mine) if (!c.author) bad(i.id, 'a comment has an author ICC does not know');

  plan.push({ i, correlation, group, existing, mine });
  const walk = hops('1', STATE[i.state]).join(' > ') || '(stays New)';
  console.log(`${String(i.id).padStart(3)}  ${i.number}  ${i.state.padEnd(11)} P${i.priority}  ${i.category}${i.subcategory ? '/' + i.subcategory : ''}  "${i.title.slice(0, 38)}"`);
  console.log(`     caller ${i.reporterEmail} | assignee ${i.assigneeEmail ?? '-'} | group ${group} | ${mine.length} comment(s) | states: New > ${walk} | ${existing ? 'ALREADY IN ServiceNow as ' + existing.number : 'will be CREATED'}${i.majorIncidentId ? ' | major incident ' + i.majorIncidentId : ''}`);
}

if (problems) { console.log(`\n${problems} problem(s). Nothing was written. Fix them and run again.`); process.exit(1); }
if (!apply) { console.log('\nDry run is clean. Run again with --apply to do it.'); process.exit(0); }

// ---------------------------------------------------------------- apply
sql(`CREATE TABLE IF NOT EXISTS icc_incident.incident_ref (
  id BIGINT NOT NULL AUTO_INCREMENT, sys_id VARCHAR(40) NOT NULL, number VARCHAR(20) NOT NULL, major_incident_id BIGINT,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), PRIMARY KEY (id), UNIQUE KEY uk_incident_ref_sys_id (sys_id), KEY idx_incident_ref_number (number))`);

const toUtc = (local) => new Date(local).toISOString().slice(0, 19).replace('T', ' ');
let failed = 0;
for (const { i, correlation, group, existing, mine } of plan) {
  try {
    let sysId; let number;
    if (existing) {
      sysId = existing.sys_id; number = existing.number;
      console.log(`\n${i.number}: already in ServiceNow as ${number}, only the link is made`);
    } else {
      const fields = {
        short_description: i.title, description: i.description, category: CATEGORY[i.category],
        impact: String(i.impact), urgency: String(i.urgency), correlation_id: correlation,
        caller_id: await lookupId('sys_user', 'email', i.reporterEmail), assignment_group: await lookupId('sys_user_group', 'name', group),
        opened_at: toUtc(i.created),
      };
      if (i.subcategory) fields.subcategory = SUBCATEGORY_SPECIAL[i.subcategory] ?? i.subcategory.toLowerCase();
      const created = await sn('POST', '/api/now/table/incident', fields);
      sysId = created.sys_id; number = created.number;
      console.log(`\n${i.number}: created in ServiceNow as ${number}`);

      // comments first: a Closed incident takes none any more
      for (const c of mine) {
        await sn('PATCH', `/api/now/table/incident/${sysId}`, { [c.type === 'WORK_NOTE' ? 'work_notes' : 'comments']: `[${c.author}] ${c.body}` });
      }
      if (mine.length) console.log(`   ${mine.length} comment(s) written`);

      const assignee = i.assigneeEmail ? await lookupId('sys_user', 'email', i.assigneeEmail) : null;
      const steps = hops('1', STATE[i.state]);
      for (let n = 0; n < steps.length; n++) {
        const step = steps[n];
        const f = { state: step };
        if (n === 0 && assignee) f.assigned_to = assignee;
        if (step === '3') f.hold_reason = HOLD[i.hold];
        if (step === '6') { f.close_code = i.code; f.close_notes = i.notes; }
        await sn('PATCH', `/api/now/table/incident/${sysId}`, f);
      }
    }

    const check = await sn('GET', `/api/now/table/incident/${sysId}?sysparm_display_value=true&sysparm_fields=number,state,priority,assigned_to,assignment_group,caller_id`);
    const wanted = { NEW: 'New', IN_PROGRESS: 'In Progress', ON_HOLD: 'On Hold', RESOLVED: 'Resolved', CLOSED: 'Closed', CANCELLED: 'Canceled' }[i.state];
    const ok = check.state === wanted;
    console.log(`   ServiceNow now: ${check.number} | ${check.state} | ${check.priority} | assigned to ${check.assigned_to || '-'} | ${check.assignment_group} | caller ${check.caller_id}  ${ok ? 'OK' : '<-- EXPECTED ' + wanted}`);
    if (!ok) failed++;

    sql(`INSERT INTO icc_incident.incident_ref (id, sys_id, number, major_incident_id) VALUES (${i.id}, '${sysId}', '${number}', ${i.majorIncidentId ?? 'NULL'})
         ON DUPLICATE KEY UPDATE sys_id = VALUES(sys_id), number = VALUES(number), major_incident_id = VALUES(major_incident_id)`);
    sql(`UPDATE icc_incident.incident SET external_id='${sysId}', external_number='${number}', correlation_id='${correlation}', sync_status='SYNCED', last_synced_at=NOW(6), last_sync_error=NULL WHERE id=${i.id}`);
  } catch (e) {
    failed++;
    console.log(`\n${i.number}: FAILED  ${e.message}`);
  }
}

console.log('\n== the keys now in incident_ref ==');
console.log(sql('SELECT CONCAT(id, "  ", number, "  ", LEFT(sys_id, 8), "...  major incident ", IFNULL(major_incident_id, "-")) FROM icc_incident.incident_ref ORDER BY id'));
console.log(failed ? `\n${failed} PROBLEM(S). Read the lines above; running it again continues where it stopped.` : '\nDONE. Next: switch the Incident service to ICC_INCIDENT_STORE=servicenow.');
process.exit(failed ? 1 : 0);
