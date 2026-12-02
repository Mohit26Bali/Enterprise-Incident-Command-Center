package com.icc.rca.service;

import com.icc.common.error.NotFoundException;
import com.icc.rca.entity.ProblemRef;
import com.icc.rca.itsm.ProblemRecord;
import com.icc.rca.repository.ProblemRefRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives every problem of ServiceNow a numeric ICC id the first time ICC sees it (D44). The id is only a key: the same problem always
 * gets the same id. The root-cause category and the link to a major incident, ICC's own data on the problem, are kept here too.
 */
@Service
public class ProblemRefService {

    private final ProblemRefRepository repository;

    public ProblemRefService(ProblemRefRepository repository) {
        this.repository = repository;
    }

    public ProblemRef forRecord(ProblemRecord record) {
        return forKey(record.sysId(), record.number());
    }

    /** The key of the problem with this ServiceNow id; it is made when ICC sees the problem for the first time. */
    public ProblemRef forKey(String sysId, String number) {
        return repository.findBySysId(sysId).orElseGet(() -> create(sysId, number));
    }

    /** The keys of a page of problems, with one query for those that exist already. */
    public Map<String, ProblemRef> forRecords(List<ProblemRecord> records) {
        Map<String, ProblemRef> keys = new HashMap<>();
        if (records.isEmpty()) {
            return keys;
        }
        repository.findBySysIdIn(records.stream().map(ProblemRecord::sysId).toList()).forEach(ref -> keys.put(ref.getSysId(), ref));
        for (ProblemRecord record : records) {
            keys.computeIfAbsent(record.sysId(), id -> create(record.sysId(), record.number()));
        }
        return keys;
    }

    /** The key for an id the screens or another service sent; there is none when ICC has never seen that problem. */
    public ProblemRef byId(Long id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Problem", id));
    }

    /** Saves ICC's own data on the problem. */
    public ProblemRef save(ProblemRef ref) {
        return repository.save(ref);
    }

    private ProblemRef create(String sysId, String number) {
        try {
            return repository.save(new ProblemRef(sysId, number));
        } catch (DataIntegrityViolationException e) {
            // Two requests saw the same new problem at the same time: the other one won, use its key.
            return repository.findBySysId(sysId).orElseThrow(() -> e);
        }
    }
}
