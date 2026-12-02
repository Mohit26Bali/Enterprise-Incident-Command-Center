/**
 * ICC / ServiceNow: groups, roles and members for THIS project only (teacher's rules 6 and 7).
 *
 * WHAT IT DOES (it only creates; it never deletes or overwrites a record):
 *   1. creates six groups, each ending in _eicc, so they are clearly ours and never mix with the groups every
 *      ServiceNow instance already has (Network, Database, Service Desk ...):
 *        Service Desk_eicc, Network_eicc, Database_eicc, Applications_eicc   (the four ICC teams, same names + _eicc)
 *        Administrators_eicc                                                   (the ICC administrator)
 *        Employees_eicc                                                        (the people who report incidents)
 *   2. gives every one of those groups at least one role (rule 7). A role that does not exist in your instance is
 *      skipped and listed, never invented.
 *   3. puts every ICC user into exactly one of these groups (rule 7), by e-mail.
 *   4. sets the last name of vinod@icc.com to "Kumar", so the name reads "Vinod Kumar".
 *
 * HOW TO RUN (you, not Claude): read it first, then in the instance open
 *   System Definition > Scripts - Background, scope "global", paste this file, press "Run script".
 *   It is safe to run twice: the second run says "already exists" for everything.
 *   Afterwards:  node scripts/check-servicenow.mjs
 *   Then switch the sync to the new groups: add  SERVICENOW_GROUP_SUFFIX=_eicc  to .env and restart the Incident service.
 *   (Before that line is there, the sync keeps using the old groups Network, Database ...)
 */
(function () {
    var SUFFIX = '_eicc';

    // name, description, roles to give (the first role that exists is enough; all that exist are given)
    var GROUPS = [
        { name: 'Service Desk' + SUFFIX,   description: 'ICC: first line support',          roles: ['itil'] },
        { name: 'Network' + SUFFIX,        description: 'ICC: network and connectivity',    roles: ['itil'] },
        { name: 'Database' + SUFFIX,       description: 'ICC: databases and data services', roles: ['itil'] },
        { name: 'Applications' + SUFFIX,   description: 'ICC: business applications',       roles: ['itil'] },
        { name: 'Administrators' + SUFFIX, description: 'ICC: administrators (problems, major incidents)',
          roles: ['itil', 'problem_manager', 'major_incident_manager'] },
        { name: 'Employees' + SUFFIX,      description: 'ICC: people who report incidents', roles: ['sn_incident_read', 'catalog'] }
    ];

    // e-mail -> group
    var MEMBERS = [
        { email: 'priya@icc.com',  group: 'Service Desk' + SUFFIX },
        { email: 'sai@icc.com',    group: 'Network' + SUFFIX },
        { email: 'sachin@icc.com', group: 'Database' + SUFFIX },
        { email: 'vinod@icc.com',  group: 'Applications' + SUFFIX },
        { email: 'mohit@icc.com',  group: 'Administrators' + SUFFIX },
        { email: 'ananya@icc.com', group: 'Employees' + SUFFIX },
        { email: 'rohan@icc.com',  group: 'Employees' + SUFFIX }
    ];

    var log = [];
    function say(text) { log.push(text); gs.print(text); }

    function first(table, field, value) {
        var gr = new GlideRecord(table);
        gr.addQuery(field, value);
        gr.setLimit(1);
        gr.query();
        return gr.next() ? gr : null;
    }

    // ---------------------------------------------------------------- 1 and 2: groups and their roles
    say('== Groups and roles ==');
    var groupIds = {};
    GROUPS.forEach(function (g) {
        var gr = first('sys_user_group', 'name', g.name);
        if (gr) {
            say('exists   group ' + g.name);
        } else {
            gr = new GlideRecord('sys_user_group');
            gr.initialize();
            gr.setValue('name', g.name);
            gr.setValue('description', g.description);
            gr.setValue('active', true);
            gr.insert();
            say('CREATED  group ' + g.name);
        }
        groupIds[g.name] = gr.getUniqueValue();

        var given = 0;
        g.roles.forEach(function (roleName) {
            var role = first('sys_user_role', 'name', roleName);
            if (!role) { say('  skipped role ' + roleName + ' (this instance does not have it)'); return; }
            var link = new GlideRecord('sys_group_has_role');
            link.addQuery('group', groupIds[g.name]);
            link.addQuery('role', role.getUniqueValue());
            link.query();
            if (link.next()) { say('  exists   role ' + roleName); given++; return; }
            link = new GlideRecord('sys_group_has_role');
            link.initialize();
            link.setValue('group', groupIds[g.name]);
            link.setValue('role', role.getUniqueValue());
            link.insert();
            say('  CREATED  role ' + roleName + ' on ' + g.name);
            given++;
        });
        if (given === 0) { say('  WARNING: ' + g.name + ' has NO role. Give it one by hand (rule 7).'); }
    });

    // ---------------------------------------------------------------- 3: members
    say('');
    say('== Members ==');
    MEMBERS.forEach(function (m) {
        var user = first('sys_user', 'email', m.email);
        if (!user) { say('MISSING  user ' + m.email + ' (run create-users-and-groups.js first)'); return; }
        var link = new GlideRecord('sys_user_grmember');
        link.addQuery('user', user.getUniqueValue());
        link.addQuery('group', groupIds[m.group]);
        link.query();
        if (link.next()) { say('exists   ' + m.email + ' in ' + m.group); return; }
        link = new GlideRecord('sys_user_grmember');
        link.initialize();
        link.setValue('user', user.getUniqueValue());
        link.setValue('group', groupIds[m.group]);
        link.insert();
        say('CREATED  ' + m.email + ' in ' + m.group);
    });

    // ---------------------------------------------------------------- 4: Vinod Kumar
    say('');
    say('== Name ==');
    var vinod = first('sys_user', 'email', 'vinod@icc.com');
    if (!vinod) {
        say('MISSING  user vinod@icc.com');
    } else if (vinod.getValue('last_name') === 'Kumar') {
        say('exists   vinod@icc.com is already "' + vinod.getDisplayValue('name') + '"');
    } else {
        vinod.setValue('last_name', 'Kumar');
        vinod.update();
        say('UPDATED  vinod@icc.com is now "' + vinod.getDisplayValue('name') + '"');
    }

    // ---------------------------------------------------------------- check: rule 7
    say('');
    say('== Check (rule 7) ==');
    var problems = 0;
    GROUPS.forEach(function (g) {
        var roles = new GlideRecord('sys_group_has_role');
        roles.addQuery('group', groupIds[g.name]);
        roles.query();
        if (!roles.hasNext()) { say('FAIL     group ' + g.name + ' has no role'); problems++; }
    });
    MEMBERS.forEach(function (m) {
        var user = first('sys_user', 'email', m.email);
        if (!user) { problems++; return; }
        var inOurs = false;
        GROUPS.forEach(function (g) {
            var link = new GlideRecord('sys_user_grmember');
            link.addQuery('user', user.getUniqueValue());
            link.addQuery('group', groupIds[g.name]);
            link.query();
            if (link.hasNext()) { inOurs = true; }
        });
        if (!inOurs) { say('FAIL     ' + m.email + ' is in none of our groups'); problems++; }
    });
    say(problems === 0 ? 'PASS     every group has a role and every ICC user is in a group'
                       : problems + ' problem(s) above');
})();
