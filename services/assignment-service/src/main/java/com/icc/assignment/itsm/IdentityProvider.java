package com.icc.assignment.itsm;

import java.util.List;
import java.util.Optional;

/**
 * Who is this person? In the ServiceNow-first design (D43, teacher's rule 6) the answer comes from ServiceNow: its users,
 * its groups. Business code asks this port and never knows which system is behind it (hard rule 6).
 * When no provider exists (icc.identity.mode=local, the default), the Assignment service checks its own table as before.
 */
public interface IdentityProvider {

    /** The person, if the login is right and the account is active. Empty for a wrong password, an unknown or a locked account. */
    Optional<Identity> authenticate(String username, String password);

    /** What ServiceNow knows about the person: its id, the login name, the full name, the e-mail and the names of the groups. */
    record Identity(String sysId, String userName, String fullName, String email, List<String> groups) {
    }
}
