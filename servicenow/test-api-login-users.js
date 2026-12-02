/**
 * ICC / ServiceNow: an EXPERIMENT to find out what lets a person's own login work through the REST API (D43).
 *
 * BACKGROUND: the seven ICC users can log in on the ServiceNow screen, but ServiceNow answers 401 when the same e-mail and
 * password are used for the REST API. The integration user, whose API login works, is "web service access only" and has the
 * identity type "Machine". Before changing the real users, this script creates TWO THROWAWAY test users that differ in just
 * those settings, so Claude can see which one matters:
 *   icc.test.wsao@icc.com     web service access only = true,  identity type unchanged
 *   icc.test.machine@icc.com  web service access only = true,  identity type = Machine
 * Both get the demo password and are put in the group Employees_eicc (which already has the REST API role).
 * It touches none of the seven real users.
 *
 * HOW TO RUN (you, not Claude): System Definition > Scripts - Background, scope "global", paste, "Run script". Tell Claude.
 * TO REMOVE THE TEST USERS AFTERWARDS: change CLEANUP to true below, run it again. It deletes only these two users.
 */
(function () {
    var CLEANUP = false;
    var PASSWORD = 'Icc@Demo2026';
    var TESTS = [
        { name: 'icc.test.wsao@icc.com',    first: 'Test', last: 'WebServiceOnly', machine: false },
        { name: 'icc.test.machine@icc.com', first: 'Test', last: 'MachineIdentity', machine: true }
    ];

    var group = new GlideRecord('sys_user_group');
    group.addQuery('name', 'Employees_eicc');
    group.setLimit(1);
    group.query();
    var hasGroup = group.next();

    TESTS.forEach(function (t) {
        var user = new GlideRecord('sys_user');
        user.addQuery('user_name', t.name);
        user.setLimit(1);
        user.query();
        var exists = user.next();

        if (CLEANUP) {
            if (exists) { user.deleteRecord(); gs.print('DELETED  ' + t.name); } else { gs.print('absent   ' + t.name); }
            return;
        }

        if (!exists) {
            user = new GlideRecord('sys_user');
            user.initialize();
            user.setValue('user_name', t.name);
            user.setValue('email', t.name);
            user.setValue('first_name', t.first);
            user.setValue('last_name', t.last);
            user.setValue('active', true);
        }
        user.user_password.setDisplayValue(PASSWORD);
        user.password_needs_reset = false;
        user.locked_out = false;
        user.web_service_access_only = true;
        if (t.machine) { user.identity_type.setDisplayValue('Machine'); }
        var id = exists ? user.update() : user.insert();
        gs.print((id ? 'SAVED    ' : 'NOT SAVED ') + t.name + ' (web service only: true, identity type: ' + (t.machine ? 'Machine' : 'unchanged') + ')');

        if (id && hasGroup) {
            var link = new GlideRecord('sys_user_grmember');
            link.addQuery('user', id);
            link.addQuery('group', group.getUniqueValue());
            link.query();
            if (!link.next()) {
                link = new GlideRecord('sys_user_grmember');
                link.initialize();
                link.setValue('user', id);
                link.setValue('group', group.getUniqueValue());
                link.insert();
                gs.print('         added to Employees_eicc');
            }
        }
    });
})();
