// ONE-OFF MIGRATION (phase D, step D7, D44): moves the local problems of ICC into ServiceNow, so that from now on the problem lives there.
//
//   node scripts/migrate-problems-to-servicenow.mjs            DRY RUN: reads MySQL and ServiceNow, prints the plan, writes NOTHING
//   node scripts/migrate-problems-to-servicenow.mjs --apply    does it
//   add  --only=1,2   to migrate only some local ids
//
// For each local problem it
//   1. creates the problem in ServiceNow (title, description, impact, urgency, opener, opened time), with the correlation id
//      icc-problem-migrated-<id> (so a second run finds it and never creates it twice),
//   2. walks it to its status with the BUTTONS of the Scripted REST API "ICC Problem Actions" (the only way ServiceNow allows: a problem's
//      state is read-only), sending the notes, the workaround, the assignee and the original of a duplicate on the way,
//   3. keeps the key in the table problem_ref under the OLD id, so the corrective actions and the audit trail stay valid,
//   4. leaves the links of the incidents alone: they stay in ICC's table problem_incident under the same ids (this instance has no field that joins an incident to a problem).
// A problem that ended as CANCELED or RISK_ACCEPTED had no reason before (ServiceNow requires one): the reason written is
// "Migrated from ICC: no reason was recorded". The old reopen count, the resolved time and the closed time cannot be written (ServiceNow
// sets them); the script prints them so you know.
// It is safe to run again: a problem already in ServiceNow is found by its correlation id and walked on from the state it is in.
// It is a one-off tool of the owner: it reads people with SQL across schemas, which a service must never do (hard rule 4).
// It never prints a password. Settings come from the project's .env (DB_USER, DB_PASSWORD, SERVICENOW_*, SERVICENOW_PROBLEM_API).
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
for (const key of ['DB_USER', 'DB_PASSWORD', 'SERVICENOW_URL', 'SERVICENOW_USER', 'SERVICENOW_PASSWORD', 'SERVICENOW_PROBLEM_API']) {
  if (!env[key]) { console.log(`Put ${key} in .env first.`); process.exit(1); }
}
const base = env.SERVICENOW_URL.replace(/\/+$/, '');
const apiBase = env.SERVICENOW_PROBLEM_API.replace(/\/+$/, '');
const auth = 'Basic ' + Buffer.from(`${env.SERVICENOW_USER}:${env.SERVICENOW_PASSWORD}`).toString('base64');
const MYSQL = env.MYSQL_BIN || 'C:/Program Files/MySQL/MySQL Server 8.4/bin/mysql.exe';
const REASON = 'Migrated from ICC: no reason was recorded';

// ---------------------------------------------------------------- the translations (libs/servicenow-client, StateMapping)
const STATE_NUMBER = { NEW: 101, ASSESS: 102, ROOT_CAUSE_ANALYSIS: 103, FIX_IN_PROGRESS: 104, RESOLVED: 106, CLOSED: 107 };
const STATE_LABEL = { NEW: 'New', ASSESS: 'Assess', ROOT_CAUSE_ANALYSIS: 'Root Cause Analysis', FIX_IN_PROGRESS: 'Fix in Progress', RESOLVED: 'Resolved', CLOSED: 'Closed' };

/** The buttons from a new problem to where this one is now: [button, state it leads to]. Null when the data cannot get there. */
function walkFor(p) {
  const steps = [];
  const upTo = (status) => {
    if (status === 'NEW') return;
    steps.push(['ASSESS', 102]);
    if (status === 'ASSESS') return;
    steps.push(['CONFIRM', 103]);
  };
  switch (p.status) {
    case 'NEW': break;
    case 'ASSESS': case 'ROOT_CAUSE_ANALYSIS': upTo(p.status); break;
    case 'FIX_IN_PROGRESS': upTo('ROOT_CAUSE_ANALYSIS'); steps.push(['FIX', 104]); break;
    case 'RESOLVED': upTo('ROOT_CAUSE_ANALYSIS'); steps.push(['FIX', 104], ['RESOLVE', 106]); break;
    case 'CLOSED':
      switch (p.code) {
        case 'FIX_APPLIED': upTo('ROOT_CAUSE_ANALYSIS'); steps.push(['FIX', 104], ['RESOLVE', 106], ['COMPLETE', 107]); break;
        case 'RISK_ACCEPTED':
          upTo('ROOT_CAUSE_ANALYSIS');
          if (p.fixNotes) steps.push(['FIX', 104]);
          steps.push(['ACCEPT_RISK', 107]);
          break;
        case 'CANCELED': upTo('ROOT_CAUSE_ANALYSIS'); steps.push(['CANCEL', 107]); break;
        case 'DUPLICATE': upTo('ROOT_CAUSE_ANALYSIS'); steps.push(['MARK_DUPLICATE', 107]); break;
        default: return null;
      }
      break;
    default: return null;
  }
  return steps;
}

// ---------------------------------------------------------------- MySQL (the mysql command line, the password only in its environment)
function sql(text) {
  const r = spawnSync(MYSQL, ['-u', env.DB_USER, '-N', '-B', '--raw', '-e', text], { env: { ...process.env, MYSQL_PWD: env.DB_PASSWORD }, encoding: 'utf8', maxBuffer: 20 * 1024 * 1024 });
  if (r.status !== 0) { console.log('MySQL said:', (r.stderr || '').split('\n').filter((l) => !/Using a password/.test(l)).join(' ').trim()); process.exit(1); }
  return r.stdout.trim();
}
const rows = (text) => (text ? text.split('\n').map((l) => JSON.parse(l)) : []);
const quote = (v) => (v == null ? 'NULL' : `'${String(v).replace(/\\/g, '\\\\').replace(/'/g, "''")}'`);

// ---------------------------------------------------------------- ServiceNow (the Table API and the problem API, as the integration user)
async function sn(method, path, body) {
  const res = await fetch(base + path, { method, headers: { Authorization: auth, Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null; try { json = JSON.parse(text); } catch { /* not json */ }
  if (!res.ok) {
    const e = json?.error;
    throw new Error(`ServiceNow ${res.status}: ${e ? `${e.message} ${e.detail ?? ''}`.replace(/\s+/g, ' ').slice(0, 300) : text.slice(0, 200)}`);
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

// ---------------------------------------------------------------- read the local problems
const where = only.length ? `AND p.id IN (${only.join(',')})` : '';
const problems = rows(sql(`
  SELECT JSON_OBJECT('id', p.id, 'number', p.number, 'title', p.title, 'description', p.description, 'status', p.status,
    'cause', p.root_cause, 'category', p.root_cause_category, 'workaround', p.workaround, 'fixNotes', p.fix_notes, 'code', p.resolution_code,
    'duplicateOfId', p.duplicate_of_id, 'applied', p.workaround_applied = 1, 'impact', p.impact, 'urgency', p.urgency,
    'majorIncidentId', p.major_incident_id, 'reopens', p.reopen_count,
    'created', DATE_FORMAT(p.created_at, '%Y-%m-%dT%H:%i:%s'), 'assigneeEmail', a.email, 'creatorEmail', c.email)
  FROM icc_rca.problem p
  LEFT JOIN icc_assignment.app_user a ON a.id = p.assigned_to_id
  LEFT JOIN icc_assignment.app_user c ON c.id = p.created_by_id
  WHERE 1=1 ${where} ORDER BY p.id`));
const links = rows(sql(`SELECT JSON_OBJECT('problemId', problem_id, 'incidentId', incident_id) FROM icc_rca.problem_incident ORDER BY problem_id, incident_id`));
const actions = rows(sql(`SELECT JSON_OBJECT('id', id, 'problemId', problem_id) FROM icc_rca.corrective_action ORDER BY id`));
const incidentKeys = new Map(rows(sql(`SELECT JSON_OBJECT('id', id, 'sysId', sys_id, 'number', number) FROM icc_incident.incident_ref`)).map((r) => [r.id, r]));

console.log(apply ? '== APPLY: writing to ServiceNow and MySQL ==' : '== DRY RUN: nothing is written ==');
console.log(`local problems: ${problems.length}, incident links: ${links.length}, corrective actions: ${actions.length}\n`);

// ---------------------------------------------------------------- check everything first
let trouble = 0;
const bad = (id, text) => { trouble++; console.log(`  PROBLEM  problem ${id}: ${text}`); };
const byId = new Map(problems.map((p) => [p.id, p]));
const plan = [];
for (const p of problems) {
  const correlation = `icc-problem-migrated-${p.id}`;
  const existing = (await sn('GET', `/api/now/table/problem?sysparm_query=${q('correlation_id=' + correlation)}&sysparm_limit=1&sysparm_fields=sys_id,number,state`))[0] ?? null;
  const steps = walkFor(p);

  if (!steps) bad(p.id, `status ${p.status} with code ${p.code} cannot be rebuilt`);
  if (p.creatorEmail && !(await lookupId('sys_user', 'email', p.creatorEmail))) bad(p.id, `creator ${p.creatorEmail} is not a user in ServiceNow`);
  if (p.assigneeEmail && !(await lookupId('sys_user', 'email', p.assigneeEmail))) bad(p.id, `assignee ${p.assigneeEmail} is not a user in ServiceNow`);
  if (steps && steps.length && !p.assigneeEmail) bad(p.id, 'a problem past New needs an assignee (Assess requires it)');
  if (steps?.some(([b]) => b === 'FIX') && (!p.cause || !p.fixNotes)) bad(p.id, 'Fix needs both the cause notes and the fix notes');
  if (steps?.some(([b]) => b === 'ACCEPT_RISK') && !p.cause) bad(p.id, 'Accept risk needs the cause notes');
  if (p.applied && !p.workaround) bad(p.id, 'the workaround was applied but there is no workaround text');
  if (p.code === 'DUPLICATE') {
    if (!p.duplicateOfId) bad(p.id, 'a duplicate needs the original');
    else if (!byId.has(p.duplicateOfId) && !only.length) bad(p.id, `the original ${p.duplicateOfId} is not a local problem`);
  }
  plan.push({ p, correlation, existing, steps });

  console.log(`${String(p.id).padStart(3)}  ${p.number}  ${p.status.padEnd(19)} ${p.code ?? ''}  "${p.title.slice(0, 40)}"`);
  console.log(`     assignee ${p.assigneeEmail ?? '-'} | creator ${p.creatorEmail ?? '-'} | buttons: ${steps ? (steps.map(([b]) => b).join(' > ') || '(stays New)') : '?'} | ${existing ? 'ALREADY IN ServiceNow as ' + existing.number : 'will be CREATED'}${p.duplicateOfId ? ' | duplicate of ' + p.duplicateOfId : ''}${p.majorIncidentId ? ' | major incident ' + p.majorIncidentId : ''}`);
  if (p.code === 'CANCELED' || p.code === 'RISK_ACCEPTED') console.log(`     note: ServiceNow needs a reason, "${REASON}" will be written`);
  if (p.reopens) console.log(`     note: it was reopened ${p.reopens} time(s); ServiceNow's reopen count starts again`);
}
const planned = new Set(problems.map((p) => p.id));
console.log(`incident links stay in ICC (table problem_incident, same ids): ${links.length}`);
for (const a of actions) if (!byId.has(a.problemId) && !only.length) bad(a.problemId, `corrective action ${a.id} belongs to a problem that is not local`);

if (trouble) { console.log(`\n${trouble} problem(s). Nothing was written. Fix them and run again.`); process.exit(1); }
if (!apply) { console.log('\nDry run is clean. Run again with --apply to do it.'); process.exit(0); }

// ---------------------------------------------------------------- apply
sql(`CREATE TABLE IF NOT EXISTS icc_rca.problem_ref (
  id BIGINT NOT NULL AUTO_INCREMENT, sys_id VARCHAR(40) NOT NULL, number VARCHAR(20) NOT NULL, major_incident_id BIGINT, root_cause_category VARCHAR(60),
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), PRIMARY KEY (id), UNIQUE KEY uk_problem_ref_sys_id (sys_id), KEY idx_problem_ref_number (number))`);

const toUtc = (local) => new Date(local).toISOString().slice(0, 19).replace('T', ' ');
const sysIds = new Map();   // old id -> sys_id in ServiceNow
const newNumbers = new Map();   // old id -> the number ServiceNow gave
let failed = 0;

// the originals of duplicates first, then the rest, then the duplicates
const ordered = [...plan.filter((x) => x.p.code !== 'DUPLICATE'), ...plan.filter((x) => x.p.code === 'DUPLICATE')];
for (const { p, correlation, existing, steps } of ordered) {
  try {
    let sysId; let number;
    const assignee = p.assigneeEmail ? await lookupId('sys_user', 'email', p.assigneeEmail) : null;
    if (existing) {
      sysId = existing.sys_id; number = existing.number;
      console.log(`\n${p.number}: already in ServiceNow as ${number}, walked on from where it is`);
    } else {
      const fields = { short_description: p.title, description: p.description, impact: String(p.impact), urgency: String(p.urgency), correlation_id: correlation, opened_at: toUtc(p.created) };
      if (p.creatorEmail) fields.opened_by = await lookupId('sys_user', 'email', p.creatorEmail);
      const created = await sn('POST', '/api/now/table/problem', fields);
      sysId = created.sys_id; number = created.number;
      console.log(`\n${p.number}: created in ServiceNow as ${number}`);
    }
    sysIds.set(p.id, sysId);
    newNumbers.set(p.id, number);

    for (const [button, after] of steps) {
      const current = Number((await sn('GET', `/api/now/table/problem/${sysId}?sysparm_fields=state`)).state);
      if (current >= after) continue;
      const body = {};
      if (button === 'ASSESS') body.assigned_to = assignee;
      if (button === 'FIX') { body.cause_notes = p.cause; body.fix_notes = p.fixNotes; if (p.workaround) body.workaround = p.workaround; }
      if (button === 'ACCEPT_RISK') {
        body.cause_notes = p.cause; body.close_notes = REASON; body.workaround_applied = p.applied;
        if (p.workaround) body.workaround = p.workaround;
      }
      if (button === 'CANCEL') body.close_notes = REASON;
      if (button === 'MARK_DUPLICATE') body.duplicate_of = sysIds.get(p.duplicateOfId);
      await sn('POST', `${apiBase}/${sysId}/${button}`, body);
      console.log(`   ${button}`);
    }
    // a New problem that has an assignee and was not walked: the assignee is set directly (ServiceNow may move it to Assess)
    if (!steps.length && assignee && !existing) await sn('PATCH', `/api/now/table/problem/${sysId}`, { assigned_to: assignee });
    // fields the buttons do not carry: the notes of a problem still being analysed, and a workaround
    if (p.status === 'ROOT_CAUSE_ANALYSIS' || p.status === 'ASSESS') {
      const extra = {};
      if (p.cause) extra.cause_notes = p.cause;
      if (p.workaround) extra.workaround = p.workaround;
      if (Object.keys(extra).length) await sn('PATCH', `/api/now/table/problem/${sysId}`, extra);
    }

    const check = await sn('GET', `/api/now/table/problem/${sysId}?sysparm_display_value=true&sysparm_fields=number,state,priority,assigned_to,opened_by,resolution_code`);
    const ok = check.state === STATE_LABEL[p.status];
    console.log(`   ServiceNow now: ${check.number} | ${check.state} | priority ${check.priority} | assigned to ${check.assigned_to?.display_value ?? check.assigned_to ?? '-'} | opened by ${check.opened_by?.display_value ?? check.opened_by ?? '-'}  ${ok ? 'OK' : '<-- EXPECTED ' + STATE_LABEL[p.status]}`);
    if (!ok) failed++;

    sql(`INSERT INTO icc_rca.problem_ref (id, sys_id, number, major_incident_id, root_cause_category) VALUES (${p.id}, ${quote(sysId)}, ${quote(number)}, ${p.majorIncidentId ?? 'NULL'}, ${quote(p.category)})
         ON DUPLICATE KEY UPDATE sys_id = VALUES(sys_id), number = VALUES(number), major_incident_id = VALUES(major_incident_id), root_cause_category = VALUES(root_cause_category)`);
  } catch (e) {
    failed++;
    console.log(`\n${p.number}: FAILED  ${e.message}`);
  }
}


console.log('\n== the keys now in problem_ref (the old id stays the key; the number is ServiceNow\'s) ==');
console.log(sql('SELECT CONCAT(id, "  ", number, "  ", LEFT(sys_id, 8), "...  major incident ", IFNULL(major_incident_id, "-"), "  category ", IFNULL(root_cause_category, "-")) FROM icc_rca.problem_ref ORDER BY id'));
console.log(failed ? `\n${failed} PROBLEM(S). Read the lines above; running it again continues where it stopped.` : '\nDONE. Next: switch the RCA service to ICC_PROBLEM_STORE=servicenow.');
process.exit(failed ? 1 : 0);
