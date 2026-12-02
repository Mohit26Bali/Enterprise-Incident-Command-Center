package com.icc.assignment.exception;

import com.icc.common.error.ApiException;
import com.icc.common.error.ErrorCode;

/** The login is checked in ServiceNow, and ServiceNow did not answer (HTTP 503, the same error format as everywhere). */
public class IdentityUnavailableException extends ApiException {
    public IdentityUnavailableException() {
        super(ErrorCode.SERVICE_UNAVAILABLE, "The login is checked in ServiceNow and it did not answer. Try again in a moment.");
    }
}
