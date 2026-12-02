// Tests the RULES of the problem buttons (servicenow/create-problem-api.js) WITHOUT an instance.
//   node scripts/test-problem-api-script.mjs
// It runs the creation script against a fake ServiceNow, takes out the two operation scripts it would store, and runs those against
// fake problems: every button, every refusal, the duplicate move. So the code that will run in ServiceNow is the code that is tested.
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const source = readFileSync(process.env.PROBLEM_API_SCRIPT || join(root, 'servicenow', 'create-problem-api.js'), 'utf8');

let failed = 0;
const check = (name, ok, detail = '') => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : '   ' + detail}`); };

// ---------------------------------------------------------------- a fake ServiceNow
class Err { constructor(status, message) { this.status = status; this.message = message; } }
const sn_ws_err = {
  NotFoundError: class extends Err { constructor(m) { super(404, m); } },
  BadRequestError: class extends Err { constructor(m) { super(400, m); } },
  ConflictError: class extends Err { constructor(m) { super(409, m); } },
};
class GlideDateTime { toString() { return '2026-11-28 10:00:00'; } }

function makeWorld() {
  const tables = { problem: [], incident: [], sys_ws_definition: [], sys_ws_operation: [] };
  let counter = 0;
  const log = { blindProblemId: false, workflowOff: 0, printed: [], stateIgnored: false, lostJournalWrites: 0 };
  const JOURNAL_FIELDS = ['work_notes', 'comments'];
  class GlideRecord {
    constructor(table) {
      this.table = table; this.where = []; this.rows = []; this.i = -1; this.rec = null; this.staged = {};
      // plain assignment (gr.work_notes = ...) is how a journal field is written: it is kept like any other staged value
      return new Proxy(this, { set(target, prop, value) { if (prop in target) target[prop] = value; else target.staged[prop] = value; return true; } });
    }
    // blindProblemId simulates the integration user that may not read or write incident.problem_id (seen live): the clause is ignored,
    // the value reads empty and a write changes nothing
    addQuery(f, v) { if (log.blindProblemId && this.table === 'incident' && f === 'problem_id') return; this.where.push([f, v]); }
    setLimit() { }
    orderBy() { }
    query() {
      this.rows = tables[this.table].filter((r) => this.where.every(([f, v]) => f === '__active' ? ![6, 7, 8].includes(Number(r.state ?? 2)) : String(r[f] ?? '') === String(v)));
      this.i = -1;
    }
    next() { this.i++; if (this.i < this.rows.length) { this.rec = this.rows[this.i]; this.staged = {}; return true; } return false; }
    hasNext() { return this.i + 1 < this.rows.length; }
    get(id) { const r = tables[this.table].find((x) => x.sys_id === id); if (!r) return false; this.rec = r; this.staged = {}; return true; }
    initialize() { this.rec = null; this.staged = {}; }
    isValidField() { return true; }
    getValue(f) { if (log.blindProblemId && this.table === 'incident' && f === 'problem_id') return ''; const v = (f in this.staged ? this.staged[f] : this.rec?.[f]); return v === undefined || v === null ? '' : String(v); }
    getUniqueValue() { return this.rec.sys_id; }
    setValue(f, v) {
      if (log.blindProblemId && this.table === 'incident' && f === 'problem_id') return;
      if (JOURNAL_FIELDS.includes(f)) { log.lostJournalWrites++; return; }   // the real setValue does not save a journal field (seen live)
      this.staged[f] = v instanceof GlideDateTime ? v.toString() : v;
    }
    setWorkflow(on) { if (on === false) log.workflowOff++; }
    isActionAborted() { return false; }
    addActiveQuery() { this.where.push(['__active', true]); }
    update() {
      for (const [f, v] of Object.entries(this.staged)) {
        if (f === 'state' && this.table === 'problem' && log.stateIgnored) continue;   // simulates a refusal that changes nothing
        this.rec[f] = v;
      }
      return this.rec.sys_id;
    }
    insert() { const id = `id${++counter}`; this.rec = { sys_id: id, ...this.staged }; tables[this.table].push(this.rec); return id; }
  }
  return { tables, log, GlideRecord };
}

// ---------------------------------------------------------------- take the two operation scripts out of the creation script
const bootstrap = makeWorld();
const printed = [];
vm.runInNewContext(source, { GlideRecord: bootstrap.GlideRecord, gs: { print: (t) => printed.push(t) }, JSON });
const ops = bootstrap.tables.sys_ws_operation;
const actionsScript = ops.find((o) => o.relative_path === '/{sys_id}/actions')?.operation_script;
const actionScript = ops.find((o) => o.http_method === 'POST')?.operation_script;
check('the creation script makes the API and two operations', bootstrap.tables.sys_ws_definition.length === 1 && ops.length === 2, JSON.stringify(printed));
check('the API id is icc_problem and both operations are active and need no ACL', bootstrap.tables.sys_ws_definition[0].service_id === 'icc_problem' && ops.every((o) => o.active === true && o.requires_acl_authorization === false));
check('the paths are /{sys_id}/actions and /{sys_id}/{action}', ops.some((o) => o.relative_path === '/{sys_id}/actions') && ops.some((o) => o.relative_path === '/{sys_id}/{action}'));
// running the creation script twice must not make a second API
vm.runInNewContext(source, { GlideRecord: bootstrap.GlideRecord, gs: { print: () => { } }, JSON });
check('run twice, it is still one API and two operations', bootstrap.tables.sys_ws_definition.length === 1 && bootstrap.tables.sys_ws_operation.length === 2);

// ---------------------------------------------------------------- run an operation against a fake problem
function run(script, world, pathParams, body, httpMethod = 'POST') {
  return vm.runInNewContext(script, { request: { pathParams, httpMethod, body: { data: body } }, response: {}, sn_ws_err, GlideRecord: world.GlideRecord, GlideDateTime });
}
function problem(world, fields) {
  const rec = { sys_id: fields.sys_id ?? `p${world.tables.problem.length + 1}`, number: fields.number ?? 'PRB0000001', state: 101, reopen_count: 0, ...fields };
  world.tables.problem.push(rec);
  return rec;
}
const press = (world, rec, action, body = {}) => run(actionScript, world, { sys_id: rec.sys_id, action }, body);
const statusOf = (r) => (r instanceof Err ? r.status : 200);

// ---- the list of buttons per state
{
  const w = makeWorld(); const p = problem(w, {});
  const expect = { 101: ['ASSESS'], 102: ['CONFIRM', 'MARK_DUPLICATE', 'CANCEL'], 103: ['FIX', 'ACCEPT_RISK', 'MARK_DUPLICATE', 'CANCEL'],
    104: ['RESOLVE', 'ACCEPT_RISK', 'RE_ANALYZE'], 106: ['COMPLETE', 'RE_ANALYZE'], 107: ['RE_ANALYZE'] };
  for (const [state, buttons] of Object.entries(expect)) {
    p.state = Number(state);
    const r = run(actionsScript, w, { sys_id: p.sys_id });
    check(`the buttons of state ${state}: ${buttons.join(', ')}`, JSON.stringify(r.actions) === JSON.stringify(buttons), JSON.stringify(r));
  }
  check('the buttons of a problem that does not exist: 404', statusOf(run(actionsScript, w, { sys_id: 'nope' })) === 404);
}

// ---- assess
{
  const w = makeWorld(); const p = problem(w, {});
  check('ASSESS without an assignee is refused (409)', statusOf(press(w, p, 'ASSESS')) === 409 && p.state === 101);
  const r = press(w, p, 'ASSESS', { assigned_to: 'u-sai' });
  check('ASSESS with an assignee: Assess (102), assignee set', r.state === '102' && p.assigned_to === 'u-sai' && JSON.stringify(r.actions) === JSON.stringify(['CONFIRM', 'MARK_DUPLICATE', 'CANCEL']), JSON.stringify(r));
  const again = press(w, p, 'ASSESS');
  check('ASSESS again (wrong state) is refused (409) and says what is allowed', statusOf(again) === 409 && /Allowed: CONFIRM/.test(again.message), again.message);
  const known = problem(w, { assigned_to: 'u-sai' });
  check('ASSESS uses the assignee the problem already has', press(w, known, 'ASSESS').state === '102');
}
// ---- confirm, fix
{
  const w = makeWorld(); const p = problem(w, { state: 102 });
  check('CONFIRM: Root Cause Analysis (103)', press(w, p, 'CONFIRM').state === '103');
  check('FIX without cause notes is refused (400)', statusOf(press(w, p, 'FIX', { fix_notes: 'x' })) === 400 && p.state === 103);
  check('FIX without fix notes is refused (400)', statusOf(press(w, p, 'FIX', { cause_notes: 'x' })) === 400 && p.state === 103);
  const r = press(w, p, 'FIX', { cause_notes: ' Memory leak ', fix_notes: 'Restart nightly', workaround: 'Restart by hand' });
  check('FIX with both notes: Fix in Progress (104), notes saved trimmed, workaround saved', r.state === '104' && p.cause_notes === 'Memory leak' && p.fix_notes === 'Restart nightly' && p.workaround === 'Restart by hand', JSON.stringify(p));
}
// ---- resolve, complete
{
  const w = makeWorld(); const p = problem(w, { state: 104 });
  check('RESOLVE without fix notes is refused (409)', statusOf(press(w, p, 'RESOLVE')) === 409 && p.state === 104);
  p.fix_notes = 'Patched';
  const r = press(w, p, 'RESOLVE');
  check('RESOLVE: Resolved (106), code fix_applied, resolved time set', r.state === '106' && r.resolution_code === 'fix_applied' && p.resolved_at === '2026-11-28 10:00:00', JSON.stringify(r));
  check('RESOLVE: the close notes default to the fix notes (ServiceNow tells them to the waiting incidents)', p.close_notes === 'Patched', p.close_notes);
  check('COMPLETE: Closed (107)', press(w, p, 'COMPLETE').state === '107');
}
// ---- accept risk
{
  const w = makeWorld(); const p = problem(w, { state: 103 });
  check('ACCEPT_RISK without a risk accepted reason is refused (400)', statusOf(press(w, p, 'ACCEPT_RISK', { cause_notes: 'Cost' })) === 400 && p.state === 103);
  check('ACCEPT_RISK without cause notes is refused (400): ServiceNow\'s data policy asks for them', statusOf(press(w, p, 'ACCEPT_RISK', { close_notes: 'Accepted by the board' })) === 400 && p.state === 103);
  check('ACCEPT_RISK with the workaround applied but not described is refused (409)', statusOf(press(w, p, 'ACCEPT_RISK', { cause_notes: 'Cost', close_notes: 'Accepted', workaround_applied: true })) === 409 && p.state === 103);
  const r = press(w, p, 'ACCEPT_RISK', { cause_notes: ' Cost ', close_notes: ' Accepted by the board ', workaround_applied: true, workaround: 'Use the standby node' });
  check('ACCEPT_RISK: Closed (107), code risk_accepted, workaround applied, reason and cause saved', r.state === '107' && r.resolution_code === 'risk_accepted' && p.workaround_applied === true && p.close_notes === 'Accepted by the board' && p.cause_notes === 'Cost', JSON.stringify(r));
  const q = problem(w, { state: 104, cause_notes: 'Known' });
  check('ACCEPT_RISK without a workaround applied is allowed', press(w, q, 'ACCEPT_RISK', { close_notes: 'Accepted' }).state === '107' && q.workaround_applied === false);
}
// ---- duplicate
{
  const w = makeWorld(); const p = problem(w, { sys_id: 'p-dup', number: 'PRB0000002', state: 102 });
  const original = problem(w, { sys_id: 'p-orig', number: 'PRB0000001', state: 103 });
  const dupOfDup = problem(w, { sys_id: 'p-d2', number: 'PRB0000003', state: 107, resolution_code: 'duplicate' });
  w.tables.incident.push({ sys_id: 'i1', problem_id: 'p-dup' }, { sys_id: 'i2', problem_id: 'p-dup' }, { sys_id: 'i3', problem_id: 'p-other' });
  check('MARK_DUPLICATE without the original is refused (400)', statusOf(press(w, p, 'MARK_DUPLICATE')) === 400);
  check('MARK_DUPLICATE of itself is refused (400)', statusOf(press(w, p, 'MARK_DUPLICATE', { duplicate_of: 'p-dup' })) === 400);
  check('MARK_DUPLICATE of a problem that does not exist is refused (404)', statusOf(press(w, p, 'MARK_DUPLICATE', { duplicate_of: 'nope' })) === 404);
  const refused = press(w, p, 'MARK_DUPLICATE', { duplicate_of: 'p-d2' });
  check('MARK_DUPLICATE of a duplicate is refused (409) and names it', statusOf(refused) === 409 && /PRB0000003/.test(refused.message), refused.message);
  check('nothing changed after the refusals', p.state === 102 && w.tables.incident.filter((i) => i.problem_id === 'p-dup').length === 2);
  const r = press(w, p, 'MARK_DUPLICATE', { duplicate_of: 'p-orig' });
  check('MARK_DUPLICATE: Closed (107), code duplicate, duplicate_of set', r.state === '107' && r.resolution_code === 'duplicate' && p.duplicate_of === 'p-orig', JSON.stringify(r));
}
// ---- cancel
{
  const w = makeWorld(); const p = problem(w, { state: 103 });
  check('CANCEL without a canceled reason is refused (400): ServiceNow\'s data policy asks for it', statusOf(press(w, p, 'CANCEL')) === 400 && p.state === 103);
  const r = press(w, p, 'CANCEL', { close_notes: ' Not needed any more ' });
  check('CANCEL: Closed (107), code canceled, the reason is saved as the close notes', r.state === '107' && r.resolution_code === 'canceled' && p.close_notes === 'Not needed any more', JSON.stringify(r));
  check('CANCEL of a Resolved problem is refused (409)', statusOf(press(w, problem(w, { state: 106 }), 'CANCEL')) === 409);
}
// ---- re-analyze
{
  const w = makeWorld();
  const mid = problem(w, { state: 104, cause_notes: 'c', fix_notes: 'f' });
  const r1 = press(w, mid, 'RE_ANALYZE');
  check('RE_ANALYZE from Fix in Progress: back to 103, nothing undone, reopen count unchanged', r1.state === '103' && mid.reopen_count === 0 && mid.fix_notes === 'f');
  const done = problem(w, { state: 107, cause_notes: 'c', fix_notes: 'f', resolution_code: 'fix_applied', resolved_at: 'x', closed_at: 'y', duplicate_of: 'z', workaround_applied: true, reopen_count: 1 });
  const r2 = press(w, done, 'RE_ANALYZE');
  check('RE_ANALYZE from Closed: back to 103, the ending is undone, the notes stay, and the reopen count is left to ServiceNow (it counts the reopen itself)',
    r2.state === '103' && done.resolved_at === '' && done.closed_at === '' && done.resolution_code === '' && done.duplicate_of === '' && done.workaround_applied === false && done.reopen_count === 1 && done.cause_notes === 'c' && done.fix_notes === 'f', JSON.stringify(done));
  check('RE_ANALYZE from New is refused (409)', statusOf(press(w, problem(w, { state: 101 }), 'RE_ANALYZE')) === 409);
}
// ---- unknown things, and a refusal inside ServiceNow
{
  const w = makeWorld(); const p = problem(w, { state: 101, assigned_to: 'u' });
  check('an unknown action is refused (400) and the known ones are listed', (() => { const r = press(w, p, 'EXPLODE'); return statusOf(r) === 400 && /ASSESS/.test(r.message); })());
  check('the action name is read without caring for upper and lower case', press(w, p, 'assess').state === '102');
  check('a problem that does not exist is refused (404)', statusOf(run(actionScript, w, { sys_id: 'nope', action: 'ASSESS' }, {})) === 404);
  const stuck = problem(w, { state: 102 });
  w.log.stateIgnored = true;
  const r = press(w, stuck, 'CONFIRM');
  check('when ServiceNow does not take the state, the button says so (409) instead of pretending', statusOf(r) === 409 && /did not move/.test(r.message), JSON.stringify(r));
  check('and it says that no rule gave a reason, and where to look', /read-problem-rules/.test(r.message), r.message);
}

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\n${failed} CHECK(S) FAILED`);
process.exit(failed === 0 ? 0 : 1);
