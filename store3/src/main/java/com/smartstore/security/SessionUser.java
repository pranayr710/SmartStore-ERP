package com.smartstore.security;

import java.io.Serializable;

/** The authenticated user stored in the HTTP session. Role is ADMIN, STAFF or CUSTOMER. */
public record SessionUser(int id, String username, String role) implements Serializable {

    public boolean isCustomer() {
        return "CUSTOMER".equals(role);
    }
}
