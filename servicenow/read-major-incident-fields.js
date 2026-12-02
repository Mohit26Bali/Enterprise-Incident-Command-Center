/**
 * ICC / ServiceNow: READ-ONLY. How does THIS instance hold a major incident? (Phase E, step E1, D44.)
 *
 * It changes NOTHING. It prints:
 *   1. every field of the incident table whose name or label has to do with "major" or "business impact", with its type and choices;
 *   2. the choices of major_incident_state (the states of a major incident) and what each is called;
 *   3. the incidents of this instance that already have a major incident state, so we can see the real values;
 *   4. the business rules and flows that mention a major incident, to learn which ones move its state;
 *   5. the roles that the integration user has for this (major_incident_manager, itil).
 * HOW TO RUN (you): System Definition > Scripts - Background, scope "global", paste, "Run script". Paste the output back to Claude.
 */
(function () {
    function say(t) { gs.print(t); }

    // 1. the fields
    var inc = new GlideRecord('incident');
    inc.setLimit(1);
    inc.query();
    inc.next();
    var fields = inc.getFields();
    var names = [];
    for (var i = 0; i < fields.size(); i++) {
        var el = fields.get(i);
        var ed = el.getED();
        var name = String(el.getName());
        var label = String(ed.getLabel());
        if (/major|business_impact|business impact|propos/i.test(name + ' ' + label)) {
            say('field: ' + name + ' | "' + label + '" | type ' + ed.getInternalType() + (ed.getReference ? ' | references ' + (ed.getReference() || '-') : ''));
            names.push(name);
        }
    }
    say('fields of incident about a major incident: ' + names.length);

    // 2. the choices of the state
    ['major_incident_state', 'major_incident_state_mim'].forEach(function (field) {
        var ch = new GlideRecord('sys_choice');
        ch.addQuery('name', 'incident');
        ch.addQuery('element', field);
        ch.addQuery('inactive', false);
        ch.orderBy('sequence');
        ch.query();
        while (ch.next()) { say('choice of ' + field + ': value "' + ch.getValue('value') + '" = ' + ch.getValue('label')); }
    });

    // 3. what the real data looks like
    if (inc.isValidField('major_incident_state')) {
        var some = new GlideRecord('incident');
        some.addQuery('major_incident_state', '!=', '');
        some.setLimit(8);
        some.query();
        var n = 0;
        while (some.next()) {
            n++;
            say('incident ' + some.getValue('number') + ' | major_incident_state=' + some.getValue('major_incident_state') + ' | state ' + some.getValue('state') + ' | priority ' + some.getValue('priority') + ' | business_impact ' + (some.isValidField('business_impact') ? String(some.getValue('business_impact') || '').substring(0, 40) : '(no such field)') + ' | "' + String(some.getValue('short_description')).substring(0, 40) + '"');
        }
        if (n === 0) { say('no incident has a major_incident_state yet'); }
    } else {
        say('incident has NO field major_incident_state on this instance');
    }

    // 4. the rules and flows that mention it
    var br = new GlideRecord('sys_script');
    br.addActiveQuery();
    br.addQuery('collection', 'incident');
    br.addQuery('script', 'CONTAINS', 'major_incident_state');
    br.query();
    while (br.next()) { say('business rule on incident: "' + br.getValue('name') + '" | when ' + br.getValue('when') + ' | insert ' + br.getValue('action_insert') + ' update ' + br.getValue('action_update')); }
    var fl = new GlideRecord('sys_hub_flow');
    fl.addActiveQuery();
    fl.addQuery('name', 'CONTAINS', 'major');
    fl.setLimit(15);
    fl.query();
    while (fl.next()) { say('flow: "' + fl.getValue('name') + '" | status ' + fl.getValue('status')); }

    // 5. the integration user
    var user = new GlideRecord('sys_user');
    user.addQuery('user_name', 'icc.integration');
    user.query();
    if (user.next()) {
        var roles = [];
        var has = new GlideRecord('sys_user_has_role');
        has.addQuery('user', user.getUniqueValue());
        has.addQuery('role.name', 'IN', 'itil,major_incident_manager,sn_major_inc_mgr,itil_admin');
        has.query();
        while (has.next()) { roles.push(has.role.getDisplayValue()); }
        say('integration user has: ' + (roles.join(', ') || '(none of itil, major_incident_manager, itil_admin)'));
    }
})();
