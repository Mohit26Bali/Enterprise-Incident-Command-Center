/**
 * ICC / ServiceNow: gives the seven ICC users a password, so the ICC login can be checked in ServiceNow (D43,
 * teacher's rule 6: the users live in ServiceNow and the same login is used by the whole application).
 *
 * WHAT IT DOES: for the users whose e-mail is one of the seven below, sets the password and clears "password needs reset",
 * so that the first login works. It touches no other user and creates or deletes nothing.
 * The password is the DEMO password that the ICC documents already use for every user. Change it here if you want another.
 * After every change it reads the user again and says whether the password was REALLY saved (the first version of this script
 * printed UPDATED even when ServiceNow had ignored the password; this one does not).
 *
 * HOW TO RUN (you, not Claude): read it first, then in the instance open
 *   System Definition > Scripts - Background, scope "global", paste this file, press "Run script".
 *   It is safe to run twice. A user that does not exist is listed, not created.
 *   Afterwards the ICC login of that person is their e-mail and this password.
 */
(function () {
    var PASSWORD = 'Icc@Demo2026';
    var EMAILS = ['mohit@icc.com', 'priya@icc.com', 'sai@icc.com', 'sachin@icc.com', 'vinod@icc.com', 'ananya@icc.com', 'rohan@icc.com'];

    EMAILS.forEach(function (email) {
        var user = new GlideRecord('sys_user');
        user.addQuery('email', email);
        user.setLimit(1);
        user.query();
        if (!user.next()) {
            gs.print('MISSING  ' + email + ' (run create-users-and-groups.js first)');
            return;
        }
        var before = parseInt(user.getValue('sys_mod_count'), 10);

        // The password field is a one-way encrypted field: it must be set through the field itself, so ServiceNow hashes it.
        user.user_password.setDisplayValue(PASSWORD);
        user.password_needs_reset = false;
        user.locked_out = false;
        user.web_service_access_only = false;
        var saved = user.update();

        var check = new GlideRecord('sys_user');
        check.get(user.getUniqueValue());
        var changed = parseInt(check.getValue('sys_mod_count'), 10) > before;
        var hasPassword = !check.user_password.nil();
        if (saved && changed && hasPassword) {
            gs.print('SAVED    ' + email + ' (' + check.getDisplayValue('name') + '): password set');
        } else {
            gs.print('NOT SAVED ' + email + ': update returned ' + saved + ', record changed ' + changed + ', password present ' + hasPassword +
                     '. A business rule or a password policy may have refused it: look at the message above this line.');
        }
    });
})();
