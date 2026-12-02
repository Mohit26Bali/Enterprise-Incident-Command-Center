/**
 * ICC / ServiceNow: the nine BUTTONS of a problem, as a Scripted REST API in ServiceNow (D31, D44, teacher's rule 3: workflows are
 * created in ServiceNow only).
 *
 * WHY: a problem's "state" is read-only in ServiceNow. A person moves a problem with buttons (Assess, Confirm, Fix ...), and each button
 * has its own rule. Writing "state" through the Table API changes nothing. So the buttons are done here, in ServiceNow, and ICC only
 * presses them. The rules were in the Spring Boot code until now; here they are the ONLY place that decides.
 *
 * WHAT IT DOES: creates (or, when it exists, updates) ONE Scripted REST API named "ICC Problem Actions" (API id icc_problem) with two operations (it does NOT link incidents: this instance has no field or table that joins an incident to a problem, so ICC keeps those links itself):
 *   GET  /{sys_id}/actions    which buttons the problem has now
 *   POST /{sys_id}/{action}   presses one: ASSESS, CONFIRM, FIX, RESOLVE, COMPLETE, ACCEPT_RISK, MARK_DUPLICATE, CANCEL, RE_ANALYZE
 * The buttons and where they work (D31):
 *   ASSESS          New (101)                       needs an assignee                          -> Assess (102)
 *   CONFIRM         Assess (102)                                                               -> Root Cause Analysis (103)
 *   FIX             Root Cause Analysis (103)       needs cause notes and fix notes            -> Fix in Progress (104)
 *   RESOLVE         Fix in Progress (104)           needs fix notes; code fix_applied; close notes default to the fix notes -> Resolved (106)
 *   COMPLETE        Resolved (106)                                                             -> Closed (107)
 *   ACCEPT_RISK     RCA (103), Fix in Progress (104)  needs cause notes and a risk accepted reason (close_notes); workaround if applied; code risk_accepted -> Closed (107)
 *   MARK_DUPLICATE  Assess (102), RCA (103)         needs the original; code duplicate -> Closed (107); ICC moves the incidents
 *   CANCEL          Assess (102), RCA (103)         needs a canceled reason (close_notes); code canceled -> Closed (107)
 *   RE_ANALYZE      Fix in Progress, Resolved, Closed   from Resolved or Closed the ending is undone (ServiceNow counts the reopen itself) -> RCA (103)
 * The reasons of Cancel and Accept risk are the problem's close_notes field (ServiceNow's form calls it "Canceled reason" and "Risk accepted
 * reason"): found by reading the instance's data policies, which also apply to scripts.
 * Telling the incidents that a problem was closed (an incident On Hold goes back to work) is done by ICC, not here: ServiceNow's own rule
 * "Update Related Incidents" did not do it for a close made through this API (seen live on 2026-11-28), and a script cannot find the covered
 * incidents because no field or table joins them to the problem on this instance.
 * A refused button answers HTTP 4xx with the reason. It changes no other table than problem.
 * It does not touch any other API, table or rule. It is safe to run twice.
 * TO SWITCH IT OFF: set UNDO to true and run it again (the API becomes inactive; it is not deleted).
 *
 * HOW TO RUN (you, not Claude): read it first, then System Definition > Scripts - Background, scope "global", paste, "Run script".
 * The output prints the PATH of each operation. Paste the output back to Claude: the path is not guessed, it is read from the instance.
 * Then run  node scripts/check-problem-api.mjs  (it makes one throwaway problem and presses every button on it).
 */
(function () {
    var UNDO = false;

    // ------------------------------------------------------------------ the code that ServiceNow will run (one line per array entry)
    // The rules table and two helpers, used by both operations.
    var COMMON = [
        'var RULES = {',
        '    ASSESS:         { from: [101],           to: 102 },',
        '    CONFIRM:        { from: [102],           to: 103 },',
        '    FIX:            { from: [103],           to: 104 },',
        '    RESOLVE:        { from: [104],           to: 106 },',
        '    COMPLETE:       { from: [106],           to: 107 },',
        '    ACCEPT_RISK:    { from: [103, 104],      to: 107 },',
        '    MARK_DUPLICATE: { from: [102, 103],      to: 107 },',
        '    CANCEL:         { from: [102, 103],      to: 107 },',
        '    RE_ANALYZE:     { from: [104, 106, 107], to: 103 }',
        '};',
        'var ORDER = ["ASSESS", "CONFIRM", "FIX", "RESOLVE", "COMPLETE", "ACCEPT_RISK", "MARK_DUPLICATE", "CANCEL", "RE_ANALYZE"];',
        'function allowed(state) {',
        '    var out = [];',
        '    for (var i = 0; i < ORDER.length; i++) { if (RULES[ORDER[i]].from.indexOf(state) >= 0) { out.push(ORDER[i]); } }',
        '    return out;',
        '}',
        'function hasText(value) { return value !== null && value !== undefined && String(value).replace(/\\s+/g, "") !== ""; }',
        'function textOf(value) { return String(value).replace(/^\\s+|\\s+$/g, ""); }'
    ];

    // GET /{sys_id}/actions
    var ACTIONS_OPERATION = COMMON.concat([
        '(function process(request, response) {',
        '    var gr = new GlideRecord("problem");',
        '    if (!gr.get(request.pathParams.sys_id)) { return new sn_ws_err.NotFoundError("There is no problem " + request.pathParams.sys_id); }',
        '    var state = parseInt(gr.getValue("state"), 10);',
        '    return { sys_id: gr.getUniqueValue(), number: gr.getValue("number"), state: String(state), actions: allowed(state) };',
        '})(request, response);'
    ]).join('\n');

    // POST /{sys_id}/{action}
    var ACTION_OPERATION = COMMON.concat([
        '(function process(request, response) {',
        '    var id = request.pathParams.sys_id;',
        '    var action = String(request.pathParams.action || "").toUpperCase();',
        '    var data = (request.body && request.body.data) ? request.body.data : {};',
        '    var rule = RULES[action];',
        '    if (!rule) { return new sn_ws_err.BadRequestError("Unknown action " + action + ". Known: " + ORDER.join(", ")); }',
        '    var gr = new GlideRecord("problem");',
        '    if (!gr.get(id)) { return new sn_ws_err.NotFoundError("There is no problem " + id); }',
        '    var number = gr.getValue("number");',
        '    var state = parseInt(gr.getValue("state"), 10);',
        '    if (rule.from.indexOf(state) < 0) {',
        '        return new sn_ws_err.ConflictError("Problem " + number + " is in state " + state + ". " + action + " is not allowed now. Allowed: " + allowed(state).join(", "));',
        '    }',
        '',
        '    if (action === "ASSESS") {',
        '        var assignee = hasText(data.assigned_to) ? data.assigned_to : gr.getValue("assigned_to");',
        '        if (!hasText(assignee)) { return new sn_ws_err.ConflictError("Assigned to is required to assess a problem"); }',
        '        gr.setValue("assigned_to", assignee);',
        '    } else if (action === "FIX") {',
        '        var cause = hasText(data.cause_notes) ? data.cause_notes : gr.getValue("cause_notes");',
        '        var fix = hasText(data.fix_notes) ? data.fix_notes : gr.getValue("fix_notes");',
        '        if (!hasText(cause)) { return new sn_ws_err.BadRequestError("Cause notes are required"); }',
        '        if (!hasText(fix)) { return new sn_ws_err.BadRequestError("Fix notes are required"); }',
        '        gr.setValue("cause_notes", textOf(cause));',
        '        gr.setValue("fix_notes", textOf(fix));',
        '        if (hasText(data.workaround)) { gr.setValue("workaround", textOf(data.workaround)); }',
        '    } else if (action === "RESOLVE") {',
        '        if (!hasText(gr.getValue("fix_notes"))) { return new sn_ws_err.ConflictError("Fix notes are required to resolve a problem"); }',
        '        gr.setValue("resolution_code", "fix_applied");',
        '        // ServiceNow\'s own rule "Update Related Incidents" tells the incidents the close notes: by default what was fixed',
        '        if (!hasText(gr.getValue("close_notes"))) { gr.setValue("close_notes", textOf(gr.getValue("fix_notes"))); }',
        '        if (!hasText(gr.getValue("resolved_at"))) { gr.setValue("resolved_at", new GlideDateTime()); }',
        '    } else if (action === "ACCEPT_RISK") {',
        '        var applied = (data.workaround_applied === true || String(data.workaround_applied) === "true");',
        '        var riskReason = hasText(data.close_notes) ? data.close_notes : gr.getValue("close_notes");',
        '        var riskCause = hasText(data.cause_notes) ? data.cause_notes : gr.getValue("cause_notes");',
        '        if (!hasText(riskReason)) { return new sn_ws_err.BadRequestError("A risk accepted reason is required"); }',
        '        if (!hasText(riskCause)) { return new sn_ws_err.BadRequestError("Cause notes are required to accept the risk"); }',
        '        gr.setValue("close_notes", textOf(riskReason));',
        '        gr.setValue("cause_notes", textOf(riskCause));',
        '        if (hasText(data.workaround)) { gr.setValue("workaround", textOf(data.workaround)); }',
        '        if (applied && !hasText(gr.getValue("workaround"))) { return new sn_ws_err.ConflictError("Describe the workaround when it has been applied"); }',
        '        gr.setValue("workaround_applied", applied);',
        '        gr.setValue("resolution_code", "risk_accepted");',
        '        if (!hasText(gr.getValue("resolved_at"))) { gr.setValue("resolved_at", new GlideDateTime()); }',
        '    } else if (action === "MARK_DUPLICATE") {',
        '        var originalId = data.duplicate_of;',
        '        if (!hasText(originalId)) { return new sn_ws_err.BadRequestError("The original problem is required"); }',
        '        if (String(originalId) === String(id)) { return new sn_ws_err.BadRequestError("A problem cannot be a duplicate of itself"); }',
        '        var original = new GlideRecord("problem");',
        '        if (!original.get(originalId)) { return new sn_ws_err.NotFoundError("There is no problem " + originalId); }',
        '        if (original.getValue("resolution_code") === "duplicate") {',
        '            return new sn_ws_err.ConflictError("Problem " + original.getValue("number") + " is itself a duplicate. Choose the original");',
        '        }',
        '        // The incidents this problem covers are kept by ICC (its own table), so ICC moves them to the original: this instance has no',
        '        // field or table that joins an incident to a problem (seen on 2026-11-28).',
        '        gr.setValue("duplicate_of", originalId);',
        '        gr.setValue("resolution_code", "duplicate");',
        '    } else if (action === "CANCEL") {',
        '        var cancelReason = hasText(data.close_notes) ? data.close_notes : gr.getValue("close_notes");',
        '        if (!hasText(cancelReason)) { return new sn_ws_err.BadRequestError("A canceled reason is required"); }',
        '        gr.setValue("close_notes", textOf(cancelReason));',
        '        gr.setValue("resolution_code", "canceled");',
        '    } else if (action === "RE_ANALYZE") {',
        '        if (state === 106 || state === 107) {',
        '            // the ending is undone: times, code and duplicate go, the notes stay. ServiceNow counts the reopen itself (seen live: a',
        '            // second +1 made it 2), so the reopen count is not touched here.',
        '            gr.setValue("resolved_at", "");',
        '            gr.setValue("closed_at", "");',
        '            gr.setValue("resolution_code", "");',
        '            gr.setValue("duplicate_of", "");',
        '            gr.setValue("workaround_applied", false);',
        '        }',
        '    }',
        '',
        '    gr.setValue("state", rule.to);',
        '    gr.update();',
        '    var aborted = (typeof gr.isActionAborted === "function") && gr.isActionAborted();',
        '',
        '    var after = new GlideRecord("problem");',
        '    after.get(id);',
        '    var now = parseInt(after.getValue("state"), 10);',
        '    if (now !== rule.to) {',
        '        return new sn_ws_err.ConflictError("ServiceNow did not move problem " + number + " to " + rule.to + "; it is " + now +',
        '            (aborted ? ". A business rule of ServiceNow stopped the change" : ". No business rule reported a reason (see servicenow/read-problem-rules.js)"));',
        '    }',
        '',
        '    return { sys_id: after.getUniqueValue(), number: number, state: String(now), resolution_code: after.getValue("resolution_code"), actions: allowed(now) };',
        '})(request, response);'
    ]).join('\n');

    // ------------------------------------------------------------------ creating the records of the API
    function say(text) { gs.print(text); }

    /** Finds a record by the given fields, or makes it; sets the fields that exist. Returns the saved record. */
    function ensure(table, where, fields) {
        var gr = new GlideRecord(table);
        for (var key in where) { gr.addQuery(key, where[key]); }
        gr.setLimit(1);
        gr.query();
        var existed = gr.next();
        if (!existed) { gr = new GlideRecord(table); gr.initialize(); }
        for (var field in fields) {
            if (gr.isValidField(field)) { gr.setValue(field, fields[field]); }
            else { say('  note: ' + table + ' has no field ' + field + ' in this release (skipped)'); }
        }
        var id = existed ? gr.update() : gr.insert();
        if (!id) { say('NOT SAVED ' + table + ' (a rule refused it): ' + JSON.stringify(where)); return null; }
        var saved = new GlideRecord(table);
        saved.get(id);
        return { record: saved, existed: existed };
    }

    var active = !UNDO;
    var api = ensure('sys_ws_definition', { service_id: 'icc_problem' }, {
        name: 'ICC Problem Actions',
        service_id: 'icc_problem',
        short_description: 'The nine buttons of a problem (ICC, D31, D44): the rules live here',
        active: active
    });
    if (!api) { return; }
    say((api.existed ? 'UPDATED  ' : 'CREATED  ') + 'Scripted REST API "ICC Problem Actions"   base path: ' + api.record.getValue('base_uri'));

    var operations = [
        { name: 'Available actions', method: 'GET', path: '/{sys_id}/actions', script: ACTIONS_OPERATION },
        { name: 'Press an action', method: 'POST', path: '/{sys_id}/{action}', script: ACTION_OPERATION }
    ];
    operations.forEach(function (op) {
        var saved = ensure('sys_ws_operation', { web_service_definition: api.record.getUniqueValue(), http_method: op.method, relative_path: op.path }, {
            name: op.name,
            web_service_definition: api.record.getUniqueValue(),
            http_method: op.method,
            relative_path: op.path,
            operation_script: op.script,
            active: active,
            requires_authentication: true,
            requires_acl_authorization: false,
            produces: 'application/json',
            consumes: 'application/json',
            short_description: op.name
        });
        if (saved) {
            say((saved.existed ? 'UPDATED  ' : 'CREATED  ') + op.method + '  ' + saved.record.getValue('operation_uri'));
        }
    });
    // An operation of an older version of this script (the three incident-link operations of 2026-11-28, which could never work on this
    // instance) is switched off, not deleted.
    var known = {};
    operations.forEach(function (op) { known[op.method + ' ' + op.path] = true; });
    var old = new GlideRecord('sys_ws_operation');
    old.addQuery('web_service_definition', api.record.getUniqueValue());
    old.addQuery('active', true);
    old.query();
    while (old.next()) {
        if (!known[old.getValue('http_method') + ' ' + old.getValue('relative_path')]) {
            old.setValue('active', false);
            old.update();
            say('DEACTIVATED  ' + old.getValue('http_method') + '  ' + old.getValue('operation_uri') + '  (not part of this script any more)');
        }
    }
    say(UNDO ? 'The API is now inactive.' : 'Done. Paste these lines to Claude, then run: node scripts/check-problem-api.mjs');
})();
