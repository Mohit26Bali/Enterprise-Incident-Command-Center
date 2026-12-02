package com.icc.majorincident.service;

import com.icc.common.error.NotFoundException;
import com.icc.majorincident.entity.MajorIncidentRef;
import com.icc.majorincident.itsm.MajorIncidentRecord;
import com.icc.majorincident.repository.MajorIncidentRefRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives every major incident of ServiceNow a numeric ICC id the first time ICC sees it (D48). The id is only a key: the same major incident
 * always gets the same id.
 */
@Service
public class MajorIncidentRefService {

    private final MajorIncidentRefRepository repository;

    public MajorIncidentRefService(MajorIncidentRefRepository repository) {
        this.repository = repository;
    }

    public MajorIncidentRef forRecord(MajorIncidentRecord record) {
        return forKey(record.sysId(), record.number());
    }

    /** The key of the incident with this ServiceNow id; it is made when ICC sees it for the first time. */
    public MajorIncidentRef forKey(String sysId, String number) {
        return repository.findBySysId(sysId).orElseGet(() -> create(sysId, number));
    }

    /** The keys of a page of major incidents, with one query for those that exist already. */
    public Map<String, MajorIncidentRef> forRecords(List<MajorIncidentRecord> records) {
        Map<String, MajorIncidentRef> keys = new HashMap<>();
        if (records.isEmpty()) {
            return keys;
        }
        repository.findBySysIdIn(records.stream().map(MajorIncidentRecord::sysId).toList()).forEach(ref -> keys.put(ref.getSysId(), ref));
        for (MajorIncidentRecord record : records) {
            keys.computeIfAbsent(record.sysId(), id -> create(record.sysId(), record.number()));
        }
        return keys;
    }

    /** The key for an id the screens or another service sent; there is none when ICC has never seen that major incident. */
    public MajorIncidentRef byId(Long id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Major incident", id));
    }

    private MajorIncidentRef create(String sysId, String number) {
        try {
            return repository.save(new MajorIncidentRef(sysId, number));
        } catch (DataIntegrityViolationException e) {
            // Two requests saw the same new major incident at the same time: the other one won, use its key.
            return repository.findBySysId(sysId).orElseThrow(() -> e);
        }
    }
}
