package com.icc.incident.service;

import com.icc.common.error.BadRequestException;
import com.icc.incident.dto.IncidentKey;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * ICC's numeric ids for incidents that ServiceNow names (D48). A major incident is read from ServiceNow (each as its sys_id and number); the
 * screens know the incident by ICC's id, which is made the first time ICC sees it. Only when the incidents live in ServiceNow.
 */
@Service
@ConditionalOnProperty(name = "icc.incident.store", havingValue = "servicenow")
public class IncidentKeyService {

    private final IncidentRefService refs;

    public IncidentKeyService(IncidentRefService refs) {
        this.refs = refs;
    }

    /** Each key is "sys_id:number". The answer has one entry per key, in the same order. */
    public List<IncidentKey> idsOf(List<String> keys) {
        return keys.stream().map(this::keyOf).toList();
    }

    private IncidentKey keyOf(String key) {
        int colon = key == null ? -1 : key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            throw new BadRequestException("An incident key is sys_id:number, but it was " + key);
        }
        String sysId = key.substring(0, colon);
        return new IncidentKey(sysId, refs.forKey(sysId, key.substring(colon + 1)).getId());
    }
}
