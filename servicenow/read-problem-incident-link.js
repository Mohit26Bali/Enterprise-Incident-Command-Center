/**
 * ICC / ServiceNow: READ-ONLY. How are an incident and a problem linked on THIS instance?
 * (D44, step D5. servicenow/read-incident-problem-field.js showed "incident has problem_id: false", and the first version of this script
 * showed that no field of incident mentions a problem. So the link is kept some other way: this version looks for it.)
 *
 * It changes NOTHING. It prints: the tables that have a column pointing at problem AND a column pointing at incident (a link table);
 * the tables with "problem" in their name; the relationships that give the problem form its "Incidents" tab; and the incident that the
 * problem with related incidents counts.
 * HOW TO RUN (you): System Definition > Scripts - Background, scope "global", paste, "Run script". Paste the output back to Claude.
 */
(function () {
    function say(t) { gs.print(t); }

    function tablesReferencing(target) {
        var names = {};
        var d = new GlideRecord('sys_dictionary');
        d.addQuery('reference', target);
        d.addQuery('active', true);
        d.query();
        while (d.next()) {
            var table = d.getValue('name');
            if (table.indexOf('var__m_') === 0 || table.indexOf('ga_') === 0) { continue; }
            names[table] = (names[table] ? names[table] + ',' : '') + d.getValue('element');
        }
        return names;
    }

    // 1. a table with a column to problem and a column to incident
    var toProblem = tablesReferencing('problem');
    var toIncident = tablesReferencing('incident');
    var both = 0;
    for (var t in toProblem) {
        if (toIncident[t]) { say('LINK TABLE? ' + t + ' | to problem: ' + toProblem[t] + ' | to incident: ' + toIncident[t]); both++; }
    }
    say('tables that point at both: ' + both);
    var names = [];
    for (var a in toProblem) { names.push(a + '(' + toProblem[a] + ')'); }
    say('tables with a column to problem: ' + names.join(' ; '));

    // 2. tables with problem in the name
    var o = new GlideRecord('sys_db_object');
    o.addQuery('name', 'CONTAINS', 'problem');
    o.addQuery('name', 'DOES NOT CONTAIN', 'var__m_');
    o.query();
    var list = [];
    while (o.next()) { list.push(o.getValue('name')); }
    say('tables named like problem: ' + list.join(', '));

    // 3. the relationships of the problem form
    var rel = new GlideRecord('sys_relationship');
    rel.addQuery('basic_apply_to', 'problem');
    rel.query();
    while (rel.next()) {
        say('relationship: ' + rel.getValue('name') + ' | applies to ' + rel.getValue('basic_apply_to') + ' | queries ' + rel.getValue('basic_query_from') + ' | ' + (rel.getValue('query_with') || '').substring(0, 200));
    }

    // 4. the problem that counts a related incident
    var p = new GlideRecord('problem');
    p.addQuery('related_incidents', '>', 0);
    p.setLimit(3);
    p.query();
    var n = 0;
    while (p.next()) {
        n++;
        say('problem ' + p.getValue('number') + ' counts ' + p.getValue('related_incidents') + ' related incident(s)');
        var by = new GlideRecord('incident');
        by.addQuery('parent', p.getUniqueValue());
        by.setLimit(3);
        by.query();
        while (by.next()) { say('  incident.parent: ' + by.getValue('number')); }
    }
    if (n === 0) { say('no problem counts related incidents'); }
})();
