package com.icc.rca.dto;

import jakarta.validation.constraints.Size;

/** Why the problem is canceled. ServiceNow requires a canceled reason; the local store ignores it. The body may be left out. */
public record CancelRequest(@Size(max = 4000) String reason) {
}
