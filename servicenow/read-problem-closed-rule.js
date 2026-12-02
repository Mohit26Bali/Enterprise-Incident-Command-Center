/**
 * ICC / ServiceNow: READ-ONLY. Which rule of ServiceNow resolves incidents when a problem closes, and which incidents does it pick?
 * (D44, step D5. Seen live on 2026-11-29: after ICC closed a problem, an incident that was On Hold (Awaiting problem) and was NOT linked to
 * that problem in ServiceNow ended up Resolved, code "Resolved by problem", notes "Related problem PRB... closed.")
 *
 * It changes NOTHING. It prints every active business rule, flow trigger or script include that mentions "Resolved by problem" or
 * "Related problem" or "Awaiting problem", with its table, when it runs, its condition and the part of its script that picks the incidents.
 * HOW TO RUN (you): System Definition > Scripts - Background, scope "global", paste, "Run script". Paste the output back to Claude.
 */
(function () {
    function say(t) { gs.print(t); }
    var words = ['Resolved by problem', 'Related problem', 'Awaiting problem', 'awaiting_problem', 'hold_reason'];

    function show(label, gr, scriptField) {
        var text = String(gr.getValue(scriptField) || '');
        var hit = words.filter(function (w) { return text.indexOf(w) >= 0; });
        if (!hit.length) { return false; }
        say('== ' + label + ': ' + gr.getValue('name') + ' (sys_id ' + gr.getUniqueValue() + ')');
        if (gr.isValidField('collection')) { say('   table: ' + gr.getValue('collection') + ' | when: ' + gr.getValue('when') + ' | order: ' + gr.getValue('order') + ' | insert ' + gr.getValue('action_insert') + ' update ' + gr.getValue('action_update')); }
        if (gr.isValidField('filter_condition') && gr.getValue('filter_condition')) { say('   filter: ' + gr.getValue('filter_condition')); }
        if (gr.isValidField('condition') && gr.getValue('condition')) { say('   condition: ' + gr.getValue('condition')); }
        say('   mentions: ' + hit.join(', '));
        say('   script (first 2500 characters):');
        say(text.substring(0, 2500));
        return true;
    }

    var found = 0;
    var br = new GlideRecord('sys_script');
    br.addActiveQuery();
    br.addQuery('script', 'CONTAINS', 'Resolved by problem').addOrCondition('script', 'CONTAINS', 'Related problem').addOrCondition('script', 'CONTAINS', 'Awaiting problem');
    br.query();
    while (br.next()) { if (show('business rule', br, 'script')) { found++; } }

    var si = new GlideRecord('sys_script_include');
    si.addActiveQuery();
    si.addQuery('script', 'CONTAINS', 'Resolved by problem').addOrCondition('script', 'CONTAINS', 'Related problem');
    si.query();
    while (si.next()) { if (show('script include', si, 'script')) { found++; } }

    say('rules found: ' + found);
})();
