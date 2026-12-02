/**
 * ICC / ServiceNow: READ-ONLY. Prints what ServiceNow's own problem buttons and business rules do, so that the Scripted REST API
 * "ICC Problem Actions" can follow them exactly instead of guessing (D31, D44). It changes NOTHING: it only reads three tables.
 *
 * WHY NOW: a live check showed that pressing Cancel on a problem that has an incident on hold did not close it, and ServiceNow
 * gave no reason. The real rule is in the instance's own UI action "Cancel" and in the business rules of the problem table.
 *
 * HOW TO RUN (you, not Claude): System Definition > Scripts - Background, scope "global", paste, "Run script".
 * Then paste the whole output back into the chat (it is long, that is expected).
 */
(function () {
    function show(text, max) {
        text = String(text || '');
        return text.length > max ? text.substring(0, max) + ' ...[cut]' : text;
    }

    // 1. the buttons of the problem form: their conditions and their scripts
    gs.print('== UI actions (the buttons) of the table problem ==');
    var ui = new GlideRecord('sys_ui_action');
    ui.addQuery('table', 'problem');
    ui.addQuery('active', true);
    ui.addQuery('name', 'CONTAINS', 'ancel')
        .addOrCondition('name', 'CONTAINS', 'e-analy')
        .addOrCondition('name', 'CONTAINS', 'uplicate')
        .addOrCondition('name', 'CONTAINS', 'isk');
    ui.query();
    while (ui.next()) {
        gs.print('--- ' + ui.getValue('name') + '  (condition: ' + show(ui.getValue('condition'), 200) + ')');
        gs.print(show(ui.getValue('script'), 1800));
    }

    // 2. the business rules that run on the problem table when it is changed
    gs.print('');
    gs.print('== Business rules on the table problem (active, on update) ==');
    var br = new GlideRecord('sys_script');
    br.addQuery('collection', 'problem');
    br.addQuery('active', true);
    br.addQuery('action_update', true);
    br.orderBy('order');
    br.query();
    while (br.next()) {
        gs.print(br.getValue('when') + ' | order ' + br.getValue('order') + ' | ' + br.getValue('name') + ' | condition: ' + show(br.getValue('condition') || br.getValue('filter_condition'), 120));
    }

    // 3. the scripts of the rules that matter for a close and a reopen
    gs.print('');
    gs.print('== Scripts of the business rules about related incidents, closing and reopening ==');
    var key = new GlideRecord('sys_script');
    key.addQuery('collection', 'problem');
    key.addQuery('active', true);
    key.addQuery('name', 'CONTAINS', 'elated')
        .addOrCondition('name', 'CONTAINS', 'eopen')
        .addOrCondition('name', 'CONTAINS', 'lose')
        .addOrCondition('name', 'CONTAINS', 'ancel');
    key.query();
    while (key.next()) {
        gs.print('--- ' + key.getValue('when') + ' | ' + key.getValue('name'));
        gs.print(show(key.getValue('script'), 1800));
    }
})();
