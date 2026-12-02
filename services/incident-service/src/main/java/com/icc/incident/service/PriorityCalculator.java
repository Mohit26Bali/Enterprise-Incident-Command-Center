package com.icc.incident.service;

import org.springframework.stereotype.Component;

/**
 * Priority from impact and urgency (DATA-MODEL, D42). 1 is High, 3 is Low for both.
 *
 * <pre>
 *             urgency 1   urgency 2   urgency 3
 * impact 1        1           2           3
 * impact 2        2           3           4
 * impact 3        3           4           4
 * </pre>
 *
 * This is the table of the ServiceNow instance (its Priority Lookup, read on 2026-11-28), so both systems give the
 * same priority. Eight cells are impact + urgency - 1; the ninth (impact 3, urgency 3) would be 5, but ServiceNow
 * has no priority 5 here, so the value is at most 4.
 * 1 is Critical, 2 High, 3 Moderate, 4 Low.
 */
@Component
public class PriorityCalculator {

    public int calculate(int impact, int urgency) {
        return Math.min(impact + urgency - 1, 4);
    }
}
