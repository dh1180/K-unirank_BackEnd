package com.kunirank.api.deployment;

import java.util.function.Supplier;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

public final class DeploymentDataSource extends AbstractRoutingDataSource {
    enum Role { QUERY, MEMBER, VOTING }

    private static final ThreadLocal<Role> currentRole = new ThreadLocal<>();

    static void select(Role role) {
        currentRole.set(role);
    }

    static void clear() {
        currentRole.remove();
    }

    public static boolean isNonQueryRole() {
        Role role = currentRole.get();
        return role != null && role != Role.QUERY;
    }

    public static <T> T withQueryRole(Supplier<T> action) {
        Role previous = currentRole.get();
        currentRole.set(Role.QUERY);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                currentRole.remove();
            } else {
                currentRole.set(previous);
            }
        }
    }

    @Override
    protected Role determineCurrentLookupKey() {
        Role role = currentRole.get();
        return role == null ? Role.QUERY : role;
    }
}
