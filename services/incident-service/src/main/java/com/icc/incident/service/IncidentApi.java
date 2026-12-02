package com.icc.incident.service;

import com.icc.common.jwt.JwtClaims;
import com.icc.common.page.PageResponse;
import com.icc.incident.dto.AddCommentRequest;
import com.icc.incident.dto.CommentResponse;
import com.icc.incident.dto.CreateIncidentRequest;
import com.icc.incident.dto.HoldRequest;
import com.icc.incident.dto.IncidentDetailResponse;
import com.icc.incident.dto.IncidentResponse;
import com.icc.incident.dto.InternalIncidentResponse;
import com.icc.incident.dto.MajorIncidentMoveRequest;
import com.icc.incident.dto.ProblemClosedRequest;
import com.icc.incident.dto.ReopenRequest;
import com.icc.incident.dto.ResolveRequest;
import com.icc.incident.dto.UpdateIncidentRequest;

/**
 * What the controllers need from the incident logic (D44). Two implementations, chosen by icc.incident.store:
 * IncidentService (the incident is in this service's own MySQL table, the default) and ServiceNowIncidentService
 * (the incident is in ServiceNow). The screens and the other services see no difference.
 */
public interface IncidentApi {

    IncidentResponse create(CreateIncidentRequest request, JwtClaims caller);

    PageResponse<IncidentResponse> list(String scopeText, String stateText, String text, int page, int size, JwtClaims caller);

    IncidentDetailResponse get(Long id, JwtClaims caller);

    IncidentResponse update(Long id, UpdateIncidentRequest request, JwtClaims caller);

    CommentResponse addComment(Long id, AddCommentRequest request, JwtClaims caller);

    IncidentResponse accept(Long id, JwtClaims caller);

    IncidentResponse hold(Long id, HoldRequest request, JwtClaims caller);

    IncidentResponse resume(Long id, JwtClaims caller);

    IncidentResponse cancel(Long id, JwtClaims caller);

    IncidentResponse resolve(Long id, ResolveRequest request, JwtClaims caller);

    IncidentResponse close(Long id, JwtClaims caller);

    IncidentResponse reopen(Long id, ReopenRequest request, JwtClaims caller);

    IncidentResponse reassign(Long id, Long teamId, JwtClaims caller);

    InternalIncidentResponse getInternal(Long id);

    InternalIncidentResponse problemClosed(Long id, ProblemClosedRequest request, JwtClaims caller);

    void linkMajorIncident(Long id, Long majorIncidentId, JwtClaims caller);

    /** The incident follows its major incident (D48): New to In Progress, then Resolved, then Closed. Only when the incidents live in ServiceNow. */
    InternalIncidentResponse moveForMajorIncident(Long id, MajorIncidentMoveRequest request, JwtClaims caller);
}
