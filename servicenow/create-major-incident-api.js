/**
 * ICC / ServiceNow: DECLARING a major incident, as a Scripted REST API in ServiceNow (Phase E, step E3, D48; teacher's rule 3: workflows are
 * created in ServiceNow only).
 *
 * WHY: a major incident is an incident whose field major_incident_state is "accepted" (found on 2026-11-29: servicenow/read-major-incident-fields.js).
 * Writing major_incident_state through the Table API is ignored by this instance (HTTP 200, nothing changes, as the state of a problem), so
 * the declaring is done here, in ServiceNow, and ICC only asks for it. Everything after that (In Progress, Resolved, Closed, the assignee, the
 * work notes) is the normal workflow of the incident, which ICC already uses (phase C).
 *
 * WHAT IT DOES: creates (or, when it exists, updates) ONE Scripted REST API named "ICC Major Incident Actions" (API id icc_major_incident) with
 * one operation:
 *   POST /{incident_sys_id}/declare     body: business_impact (required), proposed_by (a user sys_id, optional)
 *       - refused with 404 when the incident does not exist, 409 when it is finished (Resolved, Closed, Canceled) or already a major incident,
 *         400 when the business impact is missing;
 *       - sets major_incident_state = accepted, business_impact, proposed_by and proposed_on (now);
 *       - reads the incident back: when ServiceNow did not keep the state (a rule or an access rule said no), it answers 409 with that fact
 *         instead of pretending (the lesson of the problem API).
 * It changes no other table than incident. It is safe to run twice.
 * TO SWITCH IT OFF: set UNDO to true and run it again (the API becomes inactive; it is not deleted).
 *
 * HOW TO RUN (you, not Claude): read it first, then System Definition > Scripts - Background, scope "global", paste, "Run script".
 * The output prints the PATH of the operation. Paste the output back to Claude.
 * Then run  node scripts/check-major-incident-api.mjs  (it makes one throwaway incident and declares it).
 */
(function () {
    var UNDO = false;

    // ------------------------------------------------------------------ the code that ServiceNow will run (one line per array entry)
    var DECLARE_OPERATION = [
        'function hasText(value) { return value !== null && value !== undefined && String(value).replace(/\\s+/g, "") !== ""; }',
        '(function process(request, response) {',
        '    var id = request.pathParams.sys_id;',
        '    var data = (request.body && request.body.data) ? request.body.data : {};',
        '    var gr = new GlideRecord("incident");',
        '    if (!gr.get(id)) { return new sn_ws_err.NotFoundError("There is no incident " + id); }',
        '    var number = gr.getValue("number");',
        '    var state = parseInt(gr.getValue("state"), 10);',
        '    if (state === 6 || state === 7 || state === 8) {',
        '        return new sn_ws_err.ConflictError("Incident " + number + " is finished (state " + state + "): it cannot become a major incident");',
        '    }',
        '    if (gr.getValue("major_incident_state") === "accepted") {',
        '        return new sn_ws_err.ConflictError("Incident " + number + " is already a major incident");',
        '    }',
        '    if (!hasText(data.business_impact)) { return new sn_ws_err.BadRequestError("The business impact is required to declare a major incident"); }',
        '',
        '    gr.setValue("business_impact", String(data.business_impact).replace(/^\\s+|\\s+$/g, ""));',
        '    gr.setValue("major_incident_state", "accepted");',
        '    if (hasText(data.proposed_by)) { gr.setValue("proposed_by", data.proposed_by); }',
        '    gr.setValue("proposed_on", new GlideDateTime());',
        '    gr.update();',
        '    var aborted = (typeof gr.isActionAborted === "function") && gr.isActionAborted();',
        '',
        '    var after = new GlideRecord("incident");',
        '    after.get(id);',
        '    if (after.getValue("major_incident_state") !== "accepted") {',
        '        return new sn_ws_err.ConflictError("ServiceNow did not make incident " + number + " a major incident: its state is \\"" + after.getValue("major_incident_state") + "\\"" +',
        '            (aborted ? ". A business rule of ServiceNow stopped the change (for example \\"Child incident cannot be major incident\\")" : ". No rule reported a reason (see servicenow/read-major-incident-fields.js)"));',
        '    }',
        '    return { sys_id: after.getUniqueValue(), number: number, major_incident_state: after.getValue("major_incident_state"), business_impact: after.getValue("business_impact") };',
        '})(request, response);'
    ].join('\n');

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
    var api = ensure('sys_ws_definition', { service_id: 'icc_major_incident' }, {
        name: 'ICC Major Incident Actions',
        service_id: 'icc_major_incident',
        short_description: 'Declaring a major incident (ICC, D48): the rule lives here',
        active: active
    });
    if (!api) { return; }
    say((api.existed ? 'UPDATED  ' : 'CREATED  ') + 'Scripted REST API "ICC Major Incident Actions"   base path: ' + api.record.getValue('base_uri'));

    var operations = [
        { name: 'Declare a major incident', method: 'POST', path: '/{sys_id}/declare', script: DECLARE_OPERATION }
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
    say(UNDO ? 'The API is now inactive.' : 'Done. Paste these lines to Claude, then run: node scripts/check-major-incident-api.mjs');
})();
