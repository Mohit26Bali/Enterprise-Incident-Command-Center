/**
 * ICC / ServiceNow: lets the ICC users' own login work through the REST API (D43).
 *
 * WHY: ICC checks a person's login by asking ServiceNow whether their e-mail and password are accepted (one small read through the
 * REST API). ServiceNow answers 401 for these users even with the right password. The integration user, whose API login works,
 * has the role snc_platform_rest_api_access (REST API access) and the ICC users do not.
 *
 * WHAT IT DOES: gives that one role to the six _eicc groups (so every ICC user gets it through their group). It only creates
 * group-role links; it changes no user and deletes nothing. It is safe to run twice.
 * TO UNDO: in the instance open sys_group_has_role.list, filter Role = snc_platform_rest_api_access and Group name ends with _eicc,
 * and delete those rows.
 *
 * HOW TO RUN (you, not Claude): read it first, then System Definition > Scripts - Background, scope "global", paste, "Run script".
 * Then tell Claude, who repeats the login check.
 */
(function () {
    var ROLE = 'snc_platform_rest_api_access';
    var GROUPS = ['Service Desk_eicc', 'Network_eicc', 'Database_eicc', 'Applications_eicc', 'Administrators_eicc', 'Employees_eicc'];

    var role = new GlideRecord('sys_user_role');
    role.addQuery('name', ROLE);
    role.setLimit(1);
    role.query();
    if (!role.next()) {
        gs.print('This instance has no role called ' + ROLE + '. Nothing was changed.');
        return;
    }

    GROUPS.forEach(function (name) {
        var group = new GlideRecord('sys_user_group');
        group.addQuery('name', name);
        group.setLimit(1);
        group.query();
        if (!group.next()) { gs.print('MISSING  group ' + name + ' (run create-eicc-groups.js first)'); return; }

        var link = new GlideRecord('sys_group_has_role');
        link.addQuery('group', group.getUniqueValue());
        link.addQuery('role', role.getUniqueValue());
        link.query();
        if (link.next()) { gs.print('exists   ' + ROLE + ' on ' + name); return; }

        link = new GlideRecord('sys_group_has_role');
        link.initialize();
        link.setValue('group', group.getUniqueValue());
        link.setValue('role', role.getUniqueValue());
        var id = link.insert();
        gs.print(id ? 'CREATED  ' + ROLE + ' on ' + name : 'NOT SAVED ' + ROLE + ' on ' + name + ' (a rule refused it)');
    });
})();
