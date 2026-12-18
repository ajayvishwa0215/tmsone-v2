package com.tmsone.platform.transport;

import com.tmsone.platform.transport.TransportInputs.OrderInput;
import com.tmsone.platform.transport.TransportInputs.CustomerInput;
import jakarta.validation.Validator;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class IntakeOrderDraft {
    private final TransportCatalog catalog;
    private final TransportStore store;
    private final JdbcTemplate jdbc;
    private final Validator validator;

    IntakeOrderDraft(TransportCatalog catalog,TransportStore store,JdbcTemplate jdbc,Validator validator) {
        this.catalog = catalog;
        this.store = store;
        this.jdbc = jdbc;
        this.validator = validator;
    }

    public Map<String,Object> createCustomer(UUID tenant,UUID branch,UUID actor,CustomerInput input) {
        return catalog.createCustomer(new TransportScope(tenant,branch,actor),input);
    }

    @Transactional
    public Map<String,Object> create(UUID tenant,UUID branch,UUID actor,OrderInput order) {
        if (!"DRAFT".equals(order.status()) || order.customerReference() == null || order.customerReference().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Intake requires a draft order and a customer reference.");
        }
        validator.validate(order).stream().sorted(Comparator.comparing(error -> error.getPropertyPath().toString()))
            .findFirst().ifPresent(error -> {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Review " + error.getPropertyPath() + " before creating the draft.");
            });
        var scope = new TransportScope(tenant,branch,actor);
        store.lockBranch(scope);
        Boolean duplicate = jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM transport_orders WHERE tenant_id=? AND branch_id=? AND customer_id=?
                AND lower(btrim(customer_reference))=lower(?))
            """,Boolean.class,tenant,branch,order.customerId(),order.customerReference().strip());
        if (Boolean.TRUE.equals(duplicate)) throw new ResponseStatusException(HttpStatus.CONFLICT,
            "An order already uses this reference for the selected customer.");
        return catalog.saveOrder(scope,null,order);
    }
}
