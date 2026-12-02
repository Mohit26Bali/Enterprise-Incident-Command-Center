// Tests the RULES of declaring a major incident (servicenow/create-major-incident-api.js) WITHOUT an instance.
//   node scripts/test-major-incident-api-script.mjs
// It runs the creation script against a fake ServiceNow, takes out the operation script it would store, and runs that against fake incidents.
// So the code that will run in ServiceNow is the code that is tested.
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const source = readFileSync(join(root, 'servicenow', 'create-major-incident-api.js'), 'utf8');

let failed = 0;
const check = (name, ok, detail = '') => { if (!ok) failed++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : '   ' + detail}`); };

// ---------------------------------------------------------------- a fake ServiceNow
class Err { constructor(status, message) { this.status = status; this.message = message; } }
const sn_ws_err = {
  NotFoundError: class extends Err { constructor(m) { super(404, m); } },
  BadRequestError: class extends Err { constructor(m) { super(400, m); } },
  ConflictError: class extends Err { constructor(m) { super(409, m); } },
};
class GlideDateTime { toString() { return '2026-11-29 10:00:00'; } }

function makeWorld() {
  const tables = { incident: [], sys_ws_definition: [], sys_ws_operation: [] };
  let counter = 0;
  const log = { ignoreMajorState: false, aborted: false };
  class GlideRecord {
    constructor(table) { this.table = table; this.where = []; this.rows = []; this.i = -1; this.rec = null; this.staged = {}; }
    addQuery(f, v) { this.where.push([f, v]); }
    setLimit() { }
    query() { this.rows = tables[this.table].filter((r) => this.where.every(([f, v]) => String(r[f] ?? '') === String(v))); this.i = -1; }
    next() { this.i++; if (this.i < this.rows.length) { this.rec = this.rows[this.i]; this.staged = {}; return true; } return false; }
    get(id) { const r = tables[this.table].find((x) => x.sys_id === id); if (!r) return false; this.rec = r; this.staged = {}; return true; }
    initialize() { this.rec = null; this.staged = {}; }
    isValidField() { return true; }
    getValue(f) { const v = (f in this.staged ? this.staged[f] : this.rec?.[f]); return v === undefined || v === null ? '' : String(v); }
    getUniqueValue() { return this.rec.sys_id; }
    setValue(f, v) { this.staged[f] = v instanceof GlideDateTime ? v.toString() : v; }
    isActionAborted() { return log.aborted; }
    update() {
      for (const [f, v] of Object.entries(this.staged)) {
        if (f === 'major_incident_state' && log.ignoreMajorState) continue;   // the Table API and a rule of the instance ignore it (seen live)
        this.rec[f] = v;
      }
      return this.rec.sys_id;
    }
    insert() { const id = `id${++counter}`; this.rec = { sys_id: id, ...this.staged }; tables[this.table].push(this.rec); return id; }
  }
  return { tables, log, GlideRecord };
}

// ---------------------------------------------------------------- take the operation script out of the creation script
const bootstrap = makeWorld();
const printed = [];
vm.runInNewContext(source, { GlideRecord: bootstrap.GlideRecord, gs: { print: (t) => printed.push(t) }, JSON });
const ops = bootstrap.tables.sys_ws_operation;
const script = ops.find((o) => o.http_method === 'POST')?.operation_script;
check('the creation script makes the API and one operation', bootstrap.tables.sys_ws_definition.length === 1 && ops.length === 1, JSON.stringify(printed));
check('the API id is icc_major_incident, the path is /{sys_id}/declare, active and no ACL', bootstrap.tables.sys_ws_definition[0].service_id === 'icc_major_incident' && ops[0].relative_path === '/{sys_id}/declare' && ops[0].active === true && ops[0].requires_acl_authorization === false);
vm.runInNewContext(source, { GlideRecord: bootstrap.GlideRecord, gs: { print: () => { } }, JSON });
check('run twice, it is still one API and one operation', bootstrap.tables.sys_ws_definition.length === 1 && bootstrap.tables.sys_ws_operation.length === 1);

// ---------------------------------------------------------------- run the operation against a fake incident
function declare(world, id, body) {
  return vm.runInNewContext(script, { request: { pathParams: { sys_id: id }, body: { data: body } }, response: {}, sn_ws_err, GlideRecord: world.GlideRecord, GlideDateTime });
}
function incident(world, fields = {}) {
  const rec = { sys_id: `i${world.tables.incident.length + 1}`, number: 'INC0010001', state: 2, major_incident_state: '', ...fields };
  world.tables.incident.push(rec);
  return rec;
}
const status = (r) => (r instanceof Err ? r.status : 200);

{
  const w = makeWorld(); const i = incident(w);
  const r = declare(w, i.sys_id, { business_impact: ' Building B is offline ', proposed_by: 'user-1' });
  check('declare: the incident becomes a major incident (accepted)', r.major_incident_state === 'accepted' && i.major_incident_state === 'accepted', JSON.stringify(r));
  check('declare: the business impact is stored, trimmed, and the proposer and time are set', i.business_impact === 'Building B is offline' && i.proposed_by === 'user-1' && i.proposed_on === '2026-11-29 10:00:00');
  check('declare: the answer carries the incident number and the sys_id', r.number === 'INC0010001' && r.sys_id === i.sys_id);
}
{
  const w = makeWorld(); const i = incident(w);
  check('an incident that does not exist is refused (404)', status(declare(w, 'nope', { business_impact: 'x' })) === 404);
  check('the business impact is required (400)', status(declare(w, i.sys_id, {})) === 400 && status(declare(w, i.sys_id, { business_impact: '   ' })) === 400 && i.major_incident_state === '');
  declare(w, i.sys_id, { business_impact: 'x' });
  const again = declare(w, i.sys_id, { business_impact: 'x' });
  check('an incident that already is a major incident is refused (409)', status(again) === 409 && /already/.test(again.message), JSON.stringify(again));
}
for (const state of [6, 7, 8]) {
  const w = makeWorld(); const i = incident(w, { state });
  const r = declare(w, i.sys_id, { business_impact: 'x' });
  check(`a finished incident (state ${state}) cannot become a major incident (409)`, status(r) === 409 && i.major_incident_state === '', JSON.stringify(r));
}
{
  const w = makeWorld(); const i = incident(w, { state: 3 });
  check('an incident On Hold (3) can be declared', status(declare(w, i.sys_id, { business_impact: 'x' })) === 200);
}
{
  const w = makeWorld(); w.log.ignoreMajorState = true; const i = incident(w);
  const r = declare(w, i.sys_id, { business_impact: 'x' });
  check('when ServiceNow does not keep the state, the API says so (409) instead of pretending', status(r) === 409 && /did not make incident/.test(r.message), JSON.stringify(r));
  check('and it points at the diagnostic script when no rule gave a reason', /read-major-incident-fields/.test(r.message), r.message);
  w.log.aborted = true;
  check('and it names the business rule when one stopped the change', /business rule of ServiceNow stopped/.test(declare(w, i.sys_id, { business_impact: 'x' }).message));
}

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\n${failed} CHECK(S) FAILED`);
process.exit(failed === 0 ? 0 : 1);
