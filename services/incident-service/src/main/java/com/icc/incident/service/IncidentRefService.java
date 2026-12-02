package com.icc.incident.service;

import com.icc.common.error.NotFoundException;
import com.icc.incident.entity.IncidentRef;
import com.icc.incident.itsm.IncidentRecord;
import com.icc.incident.repository.IncidentRefRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives every incident of ServiceNow a numeric ICC id the first time ICC sees it (D44). The id is only a key: the same
 * incident always gets the same id, and nothing else about it is stored here.
 */
@Service
public class IncidentRefService {

    private final IncidentRefRepository repository;

    public IncidentRefService(IncidentRefRepository repository) {
        this.repository = repository;
    }

    /** The key of this incident; it is made when ICC sees the incident for the first time. */
    public IncidentRef forRecord(IncidentRecord record) {
        return forKey(record.sysId(), record.number());
    }

    /** The key of the incident with this ServiceNow id; it is made when ICC sees the incident for the first time. */
    public IncidentRef forKey(String sysId, String number) {
        return repository.findBySysId(sysId).orElseGet(() -> create(sysId, number));
    }

    /** The keys of a page of incidents, with one query for those that exist already. */
    public Map<String, IncidentRef> forRecords(List<IncidentRecord> records) {
        Map<String, IncidentRef> keys = new HashMap<>();
        if (records.isEmpty()) {
            return keys;
        }
        repository.findBySysIdIn(records.stream().map(IncidentRecord::sysId).toList())
                .forEach(ref -> keys.put(ref.getSysId(), ref));
        for (IncidentRecord record : records) {
            keys.computeIfAbsent(record.sysId(), id -> create(record.sysId(), record.number()));
        }
        return keys;
    }

    /** Links the incident to ICC's major incident that covers it (one incident belongs to at most one). */
    public IncidentRef link(IncidentRef ref, Long majorIncidentId) {
        ref.setMajorIncidentId(majorIncidentId);
        return repository.save(ref);
    }

    /** The key for an id the screens or another service sent; there is none when ICC has never seen that incident. */
    public IncidentRef byId(Long id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Incident", id));
    }

    private IncidentRef create(String sysId, String number) {
        try {
            return repository.save(new IncidentRef(sysId, number));
        } catch (DataIntegrityViolationException e) {
            // Two requests saw the same new incident at the same time: the other one won, use its key.
            return repository.findBySysId(sysId).orElseThrow(() -> e);
        }
    }
}
