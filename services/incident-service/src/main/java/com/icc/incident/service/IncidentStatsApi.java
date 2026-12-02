package com.icc.incident.service;

import com.icc.incident.dto.IncidentStatsResponse;

/**
 * The numbers the Dashboard service reads (D44). Two implementations, chosen by icc.incident.store: IncidentStatsService (counts the
 * local table, the default) and ServiceNowIncidentStatsService (ServiceNow counts). The Dashboard service sees no difference.
 */
public interface IncidentStatsApi {

    IncidentStatsResponse stats(int days);
}
