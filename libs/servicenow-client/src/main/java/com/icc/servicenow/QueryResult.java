package com.icc.servicenow;

import java.util.List;
import java.util.Map;

/** One page of records and the total number of records that match the query. */
public record QueryResult(List<Map<String, Object>> rows, long total) {
}
