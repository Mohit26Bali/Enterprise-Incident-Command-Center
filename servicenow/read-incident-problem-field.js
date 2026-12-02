/**
 * ICC / ServiceNow: READ-ONLY. Why can the integration user not read or write incident.problem_id?
 * (D44, step D5. Seen live on 2026-11-28: through the Table API and through the Scripted REST API the field is invisible to icc.integration,
 * so a query on it is ignored and a write changes nothing.)
 *
 * It changes NOTHING. It prints: whether the field exists, the roles of the integration user, and the access rules (ACLs) of the field.
 * HOW TO RUN (you): System Definition > Scripts - Background, scope "global", paste, "Run script". Paste the output back to Claude.
 */
(function () {
    var USER = 'icc.integration';
    function say(t) { gs.print(t); }

    var inc = new GlideRecord('incident');
    say('incident has problem_id: ' + inc.isValidField('problem_id'));
    var dict = new GlideRecord('sys_dictionary');
    dict.addQuery('name', 'incident');
    dict.addQuery('element', 'problem_id');
    dict.query();
    while (dict.next()) {
        say('dictionary: ' + dict.getValue('column_label') + ' | type ' + dict.getDisplayValue('internal_type') + ' | read_only ' + dict.getValue('read_only') + ' | active ' + dict.getValue('active') + ' | attributes: ' + dict.getValue('attributes'));
    }

    var user = new GlideRecord('sys_user');
    user.addQuery('user_name', USER);
    user.query();
    if (!user.next()) { say('no user ' + USER); return; }
    var roles = [];
    var has = new GlideRecord('sys_user_has_role');
    has.addQuery('user', user.getUniqueValue());
    has.query();
    while (has.next()) { roles.push(has.role.getDisplayValue()); }
    say('roles of ' + USER + ': ' + roles.join(', '));

    ['incident.problem_id', 'incident.*'].forEach(function (name) {
        var acl = new GlideRecord('sys_security_acl');
        acl.addQuery('name', name);
        acl.addQuery('active', true);
        acl.query();
        while (acl.next()) {
            var needed = [];
            var r = new GlideRecord('sys_security_acl_role');
            r.addQuery('sys_security_acl', acl.getUniqueValue());
            r.query();
            while (r.next()) { needed.push(r.sys_user_role.getDisplayValue()); }
            say('ACL ' + acl.getValue('name') + ' | ' + acl.getValue('operation') + ' | roles needed: ' + (needed.join(', ') || '(none)') + (acl.getValue('script') ? ' | has a script' : ''));
        }
    });
})();
