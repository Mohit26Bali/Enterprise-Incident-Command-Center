package com.icc.rca.repository;

import com.icc.rca.entity.ProblemRef;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ProblemRefRepository extends JpaRepository<ProblemRef, Long> {

    Optional<ProblemRef> findBySysId(String sysId);

    List<ProblemRef> findBySysIdIn(Collection<String> sysIds);
}
