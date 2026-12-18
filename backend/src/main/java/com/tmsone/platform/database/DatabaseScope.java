package com.tmsone.platform.database;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** Binds a verified operation scope to connections borrowed on the current thread. */
public final class DatabaseScope {
    private static final ThreadLocal<Branch> BRANCH = new ThreadLocal<>();
    private static final ThreadLocal<AuditContext> AUDIT = new ThreadLocal<>();

    private DatabaseScope() { }

    static Branch current() {
        return BRANCH.get();
    }

    static AuditContext audit() { return AUDIT.get(); }

    public static AuditClient auditClient() {
        AuditContext context = audit();
        return context == null ? new AuditClient("", "") : new AuditClient(context.browser(), context.platform());
    }

    static Binding bindAudit(AuditContext context) {
        AuditContext previous=AUDIT.get();
        AUDIT.set(context);
        return () -> {
            if (previous==null) AUDIT.remove();
            else AUDIT.set(previous);
        };
    }

    record AuditContext(UUID actor,String browser,String platform) { }

    public record AuditClient(String browser, String platform) { }

    public static <T> T withBranch(UUID tenant, UUID branch, Supplier<T> operation) {
        return withBranch(new Branch(tenant, branch), operation);
    }

    public static <T> T withBranch(Branch scope, Supplier<T> operation) {
        try (Binding binding = bind(scope)) {
            return operation.get();
        }
    }

    public static Binding bind(Branch scope) {
        Branch previous = current();
        if (previous != null && !previous.equals(scope)) {
            throw new IllegalStateException("Cannot change the scope of an operation already in progress");
        }
        BRANCH.set(scope);
        return () -> {
            if (previous == null) BRANCH.remove();
            else BRANCH.set(previous);
        };
    }

    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    public record Branch(UUID tenant, UUID branch) {
        public Branch {
            Objects.requireNonNull(tenant, "tenant");
            Objects.requireNonNull(branch, "branch");
        }
    }
}
