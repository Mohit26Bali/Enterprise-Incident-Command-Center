/**
 * ICC / ServiceNow: READ-ONLY. Prints how this instance turns impact + urgency into priority, so ICC's own
 * calculation (PriorityCalculator, impact + urgency - 1) can be made to agree with it.
 * It changes nothing: it only reads two tables.
 *
 * HOW TO RUN (you, not Claude): System Definition > Scripts - Background, scope "global", paste, "Run script".
 * Then paste the output back into the chat.
 */
(function () {
    function label(table, field, value) {
        var gr = new GlideRecord('sys_choice');
        gr.addQuery('name', table);
        gr.addQuery('element', field);
        gr.addQuery('value', value);
        gr.setLimit(1);
        gr.query();
        return gr.next() ? gr.getValue('label') : value;
    }

    gs.print('== Priority lookup rules (data lookup: dl_u_priority) ==');
    var lookup = new GlideRecord('dl_u_priority');
    lookup.query();
    var count = 0;
    while (lookup.next()) {
        // The column names differ between releases, so every field that is not a system field is printed.
        var parts = [];
        var fields = lookup.getFields();
        for (var i = 0; i < fields.size(); i++) {
            var f = fields.get(i);
            var name = f.getName();
            if (name.indexOf('sys_') === 0) { continue; }
            var shown = f.getDisplayValue();
            if (shown === null || shown === '') { continue; }
            parts.push(name + '=' + shown);
        }
        gs.print(parts.join(' | '));
        count++;
    }
    if (count === 0) { gs.print('(no rows: this instance may calculate priority another way)'); }

    gs.print('');
    gs.print('== Is the lookup switched on for incidents? ==');
    var dl = new GlideRecord('dl_definition');
    dl.addQuery('name', 'CONTAINS', 'priority');
    dl.query();
    while (dl.next()) {
        gs.print(dl.getValue('name') + ' | table ' + dl.getValue('matcher_table') + ' | active ' + dl.getValue('active'));
    }

    gs.print('');
    gs.print('== Priority labels ==');
    for (var p = 1; p <= 5; p++) { gs.print(p + ' = ' + label('incident', 'priority', String(p))); }
})();
