package com.tmsone.platform.digital;

import com.tmsone.platform.digital.DigitalAccess.Scope;
import com.tmsone.platform.iam.PasswordPolicyService;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class DigitalAccounts {
    private static final String ACCOUNTS = """
        SELECT p.id,p.kind,p.subject_id,p.status,p.created_at,u.username,u.display_name,u.email,m.status AS membership_status,
            coalesce(customer.name,carrier.name,driver.name) AS subject_name
        FROM digital_partner_accounts p
        JOIN tenant_memberships m ON (m.tenant_id,m.id)=(p.tenant_id,p.membership_id)
        JOIN app_users u ON u.id=m.user_id
        LEFT JOIN transport_customers customer ON (customer.tenant_id,customer.branch_id,customer.id)=(p.tenant_id,p.branch_id,p.subject_id) AND p.kind='CUSTOMER'
        LEFT JOIN digital_carriers carrier ON (carrier.tenant_id,carrier.branch_id,carrier.id)=(p.tenant_id,p.branch_id,p.subject_id) AND p.kind='CARRIER'
        LEFT JOIN transport_resources driver ON (driver.tenant_id,driver.branch_id,driver.id)=(p.tenant_id,p.branch_id,p.subject_id) AND p.kind='DRIVER'
        WHERE p.tenant_id=? AND p.branch_id=?
        """;
    private static final String SUBJECTS = """
        SELECT id,'CUSTOMER' AS kind,code,name FROM transport_customers WHERE tenant_id=? AND branch_id=?
        UNION ALL SELECT id,'CARRIER',code,name FROM digital_carriers WHERE tenant_id=? AND branch_id=? AND status<>'SUSPENDED'
        UNION ALL SELECT id,'DRIVER',code,name FROM transport_resources WHERE tenant_id=? AND branch_id=? AND kind='DRIVER'
        """;

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final PasswordPolicyService passwords;
    private final DigitalEvents events;

    DigitalAccounts(JdbcTemplate jdbc, PasswordEncoder encoder, PasswordPolicyService passwords, DigitalEvents events) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.passwords = passwords;
        this.events = events;
    }

    Actor actor(Scope scope, String displayName) {
        return new Actor(scope.kind(),scope.subjectId(),displayName);
    }

    Register register(Scope scope) {
        return new Register(jdbc.query(ACCOUNTS + " AND m.status <> 'REMOVED' ORDER BY u.display_name,u.username",
                DigitalAccounts::account, scope.tenant(),scope.branch()),
            subjects(scope));
    }

    private List<Subject> subjects(Scope scope) {
        return jdbc.query(SUBJECTS + " ORDER BY kind,name,code",
            (rs,n) -> new Subject(rs.getObject("id", UUID.class),rs.getString("kind"),rs.getString("code"),rs.getString("name")),
            scope.tenant(),scope.branch(),scope.tenant(),scope.branch(),scope.tenant(),scope.branch());
    }

    @Transactional
    public Account create(Scope scope, Invite request) {
        if (subjects(scope).stream().noneMatch(subject -> subject.id().equals(request.subjectId()) && subject.kind().equals(request.kind()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Select an active customer, carrier or driver in this branch");
        }
        passwords.validateForTenant(scope.tenant(),request.password());
        String username = request.username().strip();
        UUID userId;
        try {
            userId = jdbc.queryForObject("""
                INSERT INTO app_users(username,username_normalized,display_name,email,password_hash,status,password_changed_at)
                VALUES (?,?,?,?,?,'ACTIVE',now()) RETURNING id
                """, UUID.class,username,username.toLowerCase(Locale.ROOT),request.displayName().strip(),clean(request.email()),encoder.encode(request.password()));
        } catch (DuplicateKeyException existing) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Username or email already exists. Use a separate portal account.");
        }
        UUID membershipId = jdbc.queryForObject("""
            INSERT INTO tenant_memberships(tenant_id,user_id,default_branch_id,status,joined_at)
            VALUES (?,?,?,'ACTIVE',now()) RETURNING id
            """, UUID.class,scope.tenant(),userId,scope.branch());
        jdbc.update("""
            INSERT INTO membership_branch_grants(tenant_id,membership_id,branch_id)
            VALUES (?,?,?)
            """, scope.tenant(),membershipId,scope.branch());
        UUID id = jdbc.queryForObject("""
            INSERT INTO digital_partner_accounts(tenant_id,branch_id,membership_id,kind,subject_id,created_by)
            VALUES (?,?,?,?,?,?) RETURNING id
            """, UUID.class,scope.tenant(),scope.branch(),membershipId,request.kind(),request.subjectId(),scope.actor());
        events.record(scope,"digital.partner.created","partner_account",id);
        return find(scope,id);
    }

    @Transactional
    public Account status(Scope scope, UUID id, Status request) {
        int count = jdbc.update("""
            UPDATE digital_partner_accounts SET status=?,updated_at=now()
            WHERE tenant_id=? AND branch_id=? AND id=? AND status<>?
            """, request.status(),scope.tenant(),scope.branch(),id,request.status());
        Account account = find(scope,id);
        if (count > 0) events.record(scope,"digital.partner." + request.status().toLowerCase(Locale.ROOT),"partner_account",id);
        return account;
    }

    private Account find(Scope scope, UUID id) {
        return jdbc.query(ACCOUNTS + " AND p.id=?",DigitalAccounts::account,scope.tenant(),scope.branch(),id)
            .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Portal account was not found in this branch"));
    }

    private static Account account(ResultSet rs, int row) throws SQLException {
        return new Account(rs.getObject("id",UUID.class),rs.getString("kind"),rs.getObject("subject_id",UUID.class),
            rs.getString("subject_name"),rs.getString("username"),rs.getString("display_name"),rs.getString("email"),
            rs.getString("status"),rs.getString("membership_status"),rs.getObject("created_at",OffsetDateTime.class));
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    record Actor(String kind,UUID subjectId,String displayName) { }
    record Account(UUID id,String kind,UUID subjectId,String subjectName,String username,String displayName,String email,
                   String status,String membershipStatus,OffsetDateTime createdAt) { }
    record Subject(UUID id,String kind,String code,String name) { }
    record Register(List<Account> accounts,List<Subject> subjects) { }
    record Invite(@NotBlank @Pattern(regexp="CUSTOMER|CARRIER|DRIVER") String kind,@NotNull UUID subjectId,
                  @NotBlank @Size(max=120) @Pattern(regexp="[A-Za-z0-9][A-Za-z0-9._-]*") String username,
                  @NotBlank @Size(max=180) String displayName,@Email @Size(max=254) String email,
                  @NotBlank @Size(max=72) String password) { }
    record Status(@NotBlank @Pattern(regexp="ACTIVE|SUSPENDED") String status) { }
}
