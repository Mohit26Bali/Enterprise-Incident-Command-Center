/**
 * ICC / ServiceNow: the incident WORKFLOW RULES, kept in ServiceNow (teacher's rule 3: workflows are created in ServiceNow only; D44).
 *
 * WHY: until now these rules were in the Spring Boot code. Here they are business rules of the incident table, so a change made in
 * the ServiceNow portal obeys the same rules as a change made through ICC.
 *
 * WHAT IT DOES: creates (or, when it exists, updates) SIX business rules on the table incident. Each is named "ICC: ..." and only
 * acts on incidents whose assignment group ends with _eicc, so the instance's own incidents and rules are not touched.
 *   1. ICC: closed and cancelled incidents are final          no change at all after Closed or Canceled
 *   2. ICC: cancel only from New, In Progress or On Hold
 *   3. ICC: reopen only from Resolved, with a comment          Resolved back to New / In Progress needs a comment
 *   4. ICC: on hold needs a reason
 *   5. ICC: resolve needs a close code and notes
 *   6. ICC: a new team gets the incident as New, unassigned    changing the assignment group resets state and assignee
 * It deletes nothing and changes no other rule.
 * TO SWITCH THEM OFF: set UNDO to true and run it again (the six rules become inactive; they are not deleted).
 *
 * HOW TO RUN (you, not Claude): read it first, then System Definition > Scripts - Background, scope "global", paste, "Run script".
 * Afterwards a refused move answers HTTP 403 with "aborted by Business Rule 'ICC: ...'" and the reason; ICC shows it as a conflict.
 */
(function () {
    var UNDO = false;

    // The test every rule starts with: is this an ICC incident? (its assignment group, now or before, ends with _eicc)
    var IS_ICC =
        'function isIcc(record) {\n' +
        '    var name = String(record.assignment_group.getDisplayValue() || "");\n' +
        '    return name.length >= 5 && name.substring(name.length - 5) === "_eicc";\n' +
        '}\n';

    function rule(body) {
        return IS_ICC + '(function executeRule(current, previous) {\n' + body + '\n})(current, previous);';
    }

    var RULES = [
        {
            name: 'ICC: a new team gets the incident as New, unassigned', order: 50,
            description: 'Changing the assignment group of an open ICC incident puts it back to New with nobody assigned (the new team must accept it).',
            script: rule(
                '    if (current.isNewRecord() || !current.assignment_group.changes()) { return; }\n' +
                '    if (!isIcc(current) && !isIcc(previous)) { return; }\n' +
                '    var s = parseInt(previous.state, 10);\n' +
                '    if (s === 1 || s === 2 || s === 3) {\n' +
                '        current.state = 1;\n' +
                '        current.assigned_to = "";\n' +
                '        current.hold_reason = "";\n' +
                '    }')
        },
        {
            name: 'ICC: closed and cancelled incidents are final', order: 100,
            description: 'After Closed or Canceled an ICC incident cannot be changed any more (a new incident is reported instead).',
            script: rule(
                '    if (current.isNewRecord() || !isIcc(previous)) { return; }\n' +
                '    var s = parseInt(previous.state, 10);\n' +
                '    if (s === 7 || s === 8) {\n' +
                '        gs.addErrorMessage("This incident is " + (s === 7 ? "closed" : "cancelled") + " and is final. Report a new incident instead.");\n' +
                '        current.setAbortAction(true);\n' +
                '    }')
        },
        {
            name: 'ICC: cancel only from New, In Progress or On Hold', order: 110,
            description: 'A cancel is refused unless the incident was New, In Progress or On Hold.',
            script: rule(
                '    if (!isIcc(current) || !current.state.changesTo(8)) { return; }\n' +
                '    var s = parseInt(previous.state, 10);\n' +
                '    if (!(s === 1 || s === 2 || s === 3)) {\n' +
                '        gs.addErrorMessage("Only a New, In Progress or On Hold incident can be cancelled.");\n' +
                '        current.setAbortAction(true);\n' +
                '    }')
        },
        {
            name: 'ICC: reopen only from Resolved, with a comment', order: 120,
            description: 'Moving a Resolved incident back to New or In Progress needs a comment (the reason).',
            script: rule(
                '    if (!isIcc(current) || parseInt(previous.state, 10) !== 6) { return; }\n' +
                '    var now = parseInt(current.state, 10);\n' +
                '    if ((now === 1 || now === 2) && !current.comments.changes()) {\n' +
                '        gs.addErrorMessage("A reopen needs a comment that says why.");\n' +
                '        current.setAbortAction(true);\n' +
                '    }')
        },
        {
            name: 'ICC: on hold needs a reason', order: 130,
            description: 'An incident cannot be put On Hold without a hold reason.',
            script: rule(
                '    if (!isIcc(current) || !current.state.changesTo(3)) { return; }\n' +
                '    if (current.hold_reason.nil()) {\n' +
                '        gs.addErrorMessage("An incident put On Hold needs a hold reason.");\n' +
                '        current.setAbortAction(true);\n' +
                '    }')
        },
        {
            name: 'ICC: resolve needs a close code and notes', order: 140,
            description: 'An incident cannot be Resolved without a close code and close notes.',
            script: rule(
                '    if (!isIcc(current) || !current.state.changesTo(6)) { return; }\n' +
                '    if (current.close_code.nil() || current.close_notes.nil()) {\n' +
                '        gs.addErrorMessage("Resolving needs a close code and close notes.");\n' +
                '        current.setAbortAction(true);\n' +
                '    }')
        }
    ];

    RULES.forEach(function (def) {
        var gr = new GlideRecord('sys_script');
        gr.addQuery('name', def.name);
        gr.addQuery('collection', 'incident');
        gr.setLimit(1);
        gr.query();
        var exists = gr.next();
        if (!exists) {
            gr = new GlideRecord('sys_script');
            gr.initialize();
        }
        gr.setValue('name', def.name);
        gr.setValue('collection', 'incident');
        gr.setValue('when', 'before');
        gr.setValue('order', def.order);
        gr.setValue('active', !UNDO);
        gr.setValue('advanced', true);
        gr.setValue('action_insert', false);
        gr.setValue('action_update', true);
        gr.setValue('action_delete', false);
        gr.setValue('action_query', false);
        gr.setValue('description', def.description);
        gr.setValue('script', def.script);
        var id = exists ? gr.update() : gr.insert();
        gs.print((id ? (exists ? 'UPDATED  ' : 'CREATED  ') : 'NOT SAVED ') + def.name + (UNDO ? ' (inactive)' : ''));
    });
})();
