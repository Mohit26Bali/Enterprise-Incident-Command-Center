/**
 * ICC / ServiceNow: READ-ONLY. Finds out why pressing Cancel on a problem through the ICC API is refused by a business rule of ServiceNow
 * (D44). It changes NOTHING: it only reads. It prints four things:
 *   1. what ServiceNow's own Cancel (and Mark Duplicate) button really does: the function in the UI script "ProblemModalUIHelpers";
 *   2. the rules of ServiceNow's script include ProblemStateUtils about cancelling and duplicates (who may cancel, what is set);
 *   3. the data policies on the table problem (the mandatory fields when a problem is closed);
 *   4. the active business rules on the table problem whose script can stop a change (setAbortAction).
 *
 * HOW TO RUN (you, not Claude): System Definition > Scripts - Background, scope "global", paste, "Run script".
 * Then paste the whole output back into the chat. It is long on purpose.
 */
(function () {
    function around(text, marker, before, after) {
        text = String(text || '');
        var at = text.indexOf(marker);
        if (at < 0) { return '(not found: ' + marker + ')'; }
        return text.substring(Math.max(0, at - before), Math.min(text.length, at + after));
    }

    // 1. the real Cancel button
    gs.print('== 1. UI script ProblemModalUIHelpers: problem_Cancel and onMarkDuplicate ==');
    var ui = new GlideRecord('sys_ui_script');
    ui.addQuery('name', 'CONTAINS', 'ProblemModalUIHelpers');
    ui.setLimit(1);
    ui.query();
    if (ui.next()) {
        var src = ui.getValue('script');
        gs.print('--- problem_Cancel');
        gs.print(around(src, 'problem_Cancel', 0, 2200));
        gs.print('--- onMarkDuplicate');
        gs.print(around(src, 'onMarkDuplicate', 0, 1500));
    } else {
        gs.print('(no UI script named ProblemModalUIHelpers)');
    }

    // 2. the rules of the state helper
    gs.print('');
    gs.print('== 2. Script include ProblemStateUtils: canMarkDuplicateOrCancel and the cancel / duplicate methods ==');
    var inc = new GlideRecord('sys_script_include');
    inc.addQuery('name', 'ProblemStateUtils');
    inc.setLimit(1);
    inc.query();
    if (inc.next()) {
        var util = inc.getValue('script');
        gs.print('--- canMarkDuplicateOrCancel');
        gs.print(around(util, 'canMarkDuplicateOrCancel', 0, 700));
        gs.print('--- anything about cancel');
        gs.print(around(util, 'ancel', 300, 1200));
    } else {
        gs.print('(no script include named ProblemStateUtils)');
    }

    // 3. the data policies of the table problem
    gs.print('');
    gs.print('== 3. Data policies on the table problem (active) ==');
    var dp = new GlideRecord('sys_data_policy2');
    dp.addQuery('model_table', 'problem');
    dp.addQuery('active', true);
    dp.query();
    while (dp.next()) {
        gs.print('--- ' + dp.getValue('short_description') + '   (when: ' + dp.getValue('conditions') + ')   applies to scripts/web services: ' + dp.getValue('apply_import_set') + '/' + dp.getValue('apply_soap'));
        var rule = new GlideRecord('sys_data_policy_rule');
        rule.addQuery('sys_data_policy', dp.getUniqueValue());
        rule.query();
        while (rule.next()) {
            gs.print('      field ' + rule.getValue('table_field') + ' | mandatory: ' + rule.getValue('mandatory') + ' | disabled: ' + rule.getValue('disabled'));
        }
    }

    // 4. business rules that can stop a change
    gs.print('');
    gs.print('== 4. Active before-rules on the table problem whose script contains setAbortAction ==');
    var br = new GlideRecord('sys_script');
    br.addQuery('collection', 'problem');
    br.addQuery('active', true);
    br.addQuery('when', 'before');
    br.addQuery('script', 'CONTAINS', 'setAbortAction');
    br.query();
    while (br.next()) {
        gs.print('--- ' + br.getValue('name') + ' | order ' + br.getValue('order') + ' | condition: ' + (br.getValue('condition') || br.getValue('filter_condition')));
        gs.print(around(br.getValue('script'), 'setAbortAction', 700, 500));
    }
    gs.print('== end ==');
})();
