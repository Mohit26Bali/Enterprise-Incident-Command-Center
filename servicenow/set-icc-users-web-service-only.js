/**
 * ICC / ServiceNow: lets the seven ICC users log in to ICC through ServiceNow's REST API (D43, teacher's rule 6).
 *
 * WHY: tested on this instance on 2026-11-28: a user with "Web service access only" can log in through the REST API; an ordinary
 * (human) user gets 401 even with the right password. ServiceNow sets the identity type to Machine for such a user by itself.
 *
 * WHAT IT DOES:
 *   1. sets "Web service access only" on the seven ICC users (listed below, by e-mail). Passwords, groups and roles stay as they are.
 *   2. deletes the two throwaway test users of the experiment (icc.test.wsao@icc.com and icc.test.machine@icc.com), if they exist.
 *   It touches no other user. After every change it reads the user again and says whether it is REALLY saved.
 * SIDE EFFECT: these seven users can no longer sign in on ServiceNow's own screens (ICC is their screen). Your own admin account is
 * not touched. TO UNDO: open a user and untick "Web service access only" (the identity type then goes back to Human), or set UNDO to
 * true below and run the script again.
 *
 * HOW TO RUN (you, not Claude): read it first, then System Definition > Scripts - Background, scope "global", paste, "Run script".
 * Then tell Claude, who repeats the login check.
 */
(function () {
    var UNDO = false;
    var EMAILS = ['mohit@icc.com', 'priya@icc.com', 'sai@icc.com', 'sachin@icc.com', 'vinod@icc.com', 'ananya@icc.com', 'rohan@icc.com'];
    var TEST_USERS = ['icc.test.wsao@icc.com', 'icc.test.machine@icc.com'];

    // 2. the experiment's users
    if (!UNDO) {
        TEST_USERS.forEach(function (name) {
            var test = new GlideRecord('sys_user');
            test.addQuery('user_name', name);
            test.setLimit(1);
            test.query();
            if (test.next()) { test.deleteRecord(); gs.print('DELETED  test user ' + name); } else { gs.print('absent   test user ' + name); }
        });
    }

    // 1. the seven real users
    EMAILS.forEach(function (email) {
        var user = new GlideRecord('sys_user');
        user.addQuery('email', email);
        user.setLimit(1);
        user.query();
        if (!user.next()) { gs.print('MISSING  ' + email + ' (run create-users-and-groups.js first)'); return; }

        user.web_service_access_only = !UNDO;
        if (UNDO) { user.identity_type.setDisplayValue('Human'); }
        var saved = user.update();

        var check = new GlideRecord('sys_user');
        check.get(user.getUniqueValue());
        var flag = String(check.getValue('web_service_access_only')) === 'true' || check.getValue('web_service_access_only') === '1';
        var ok = saved && (flag === !UNDO);
        gs.print((ok ? 'SAVED    ' : 'NOT SAVED ') + email + ': web service access only = ' + flag +
                 ', identity type = ' + check.identity_type.getDisplayValue());
    });
})();
