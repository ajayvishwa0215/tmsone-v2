package com.tmsone.platform.integrations;

import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.iam.CurrentUser;
import jakarta.annotation.PreDestroy;
import java.lang.management.ManagementFactory;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.apache.qpid.protonj2.client.Client;
import org.apache.qpid.protonj2.client.ConnectionOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class SystemDiagnostics {
    private static final List<String> CHECK_KEYS=List.of("DATABASE","FLYWAY","REDIS","RABBITMQ");
    private final DataSource db;
    private final NamedParameterJdbcTemplate jdbc;
    private final RedisConnectionFactory redis;
    private final String brokerHost;
    private final int brokerPort;
    private final String brokerUser;
    private final String brokerPassword;
    private final boolean brokerTls;
    private final String brokerVhost;
    private final ExecutorService probes=Executors.newFixedThreadPool(4,
        Thread.ofPlatform().daemon().name("tmsone-health-",0).factory());

    SystemDiagnostics(DataSource db,NamedParameterJdbcTemplate jdbc,RedisConnectionFactory redis,
            @Value("${spring.rabbitmq.host}") String brokerHost,@Value("${spring.rabbitmq.port:5672}") int brokerPort,
            @Value("${spring.rabbitmq.username}") String brokerUser,@Value("${spring.rabbitmq.password}") String brokerPassword,
            @Value("${spring.rabbitmq.ssl.enabled:false}") boolean brokerTls,
            @Value("${spring.rabbitmq.virtual-host:}") String brokerVhost) {
        this.db=db;
        this.jdbc=jdbc;
        this.redis=redis;
        this.brokerHost=brokerHost;
        this.brokerPort=brokerPort;
        this.brokerUser=brokerUser;
        this.brokerPassword=brokerPassword;
        this.brokerTls=brokerTls;
        this.brokerVhost=brokerVhost;
    }

    Health read(CurrentUser actor, UUID tenant, UUID branch) {
        var checks=new ArrayList<>(technicalChecks());
        checks.add(new Check("MAIL","NOT_CONFIGURED",null,"NO_PROVIDER_DELIVERY"));
        var runtime=Runtime.getRuntime();
        var jvm=new Jvm(runtime.totalMemory()-runtime.freeMemory(),runtime.maxMemory(),runtime.availableProcessors(),
            ManagementFactory.getRuntimeMXBean().getUptime());
        Queue queue=null;
        if(checks.stream().anyMatch(check->"DATABASE".equals(check.key()) && "UP".equals(check.status()))) {
            try {
                queue = tenant == null ? platformQueue(actor)
                    : DatabaseScope.withBranch(tenant, branch, () -> queue(tenant, branch));
            }
            catch(RuntimeException unavailable){checks.add(new Check("QUEUE_DATABASE","UNKNOWN",null,"QUEUE_UNAVAILABLE"));}
        }
        String status=checks.stream().anyMatch(check->"DOWN".equals(check.status()) || "UNKNOWN".equals(check.status()))
            ? "DEGRADED" : "UP";
        return new Health(status,OffsetDateTime.now(),checks,jvm,queue,List.of(
            new Worker("OUTBOX_DISPATCH","NOT_CONFIGURED"),
            new Worker("PROVIDER_RETRY","NOT_CONFIGURED"),
            new Worker("LOCAL_PREVIEW","ON_DEMAND")
        ));
    }

    private List<Check> technicalChecks() {
        List<Callable<Check>> work=List.of(
            ()->probe("DATABASE",this::database),
            ()->probe("FLYWAY",this::flyway),
            ()->probe("REDIS",()->{
                try(var connection=redis.getConnection()){
                    if(!"PONG".equalsIgnoreCase(connection.ping()))throw new IllegalStateException();
                    return "PONG";
                }
            }),
            ()->probe("RABBITMQ",this::broker)
        );
        var results=new ArrayList<Check>(work.size());
        try {
            List<Future<Check>> requests=probes.invokeAll(work,3,TimeUnit.SECONDS);
            for(int i=0;i<requests.size();i++) {
                var request=requests.get(i);
                String key=CHECK_KEYS.get(i);
                if(request.isCancelled())results.add(new Check(key,"UNKNOWN",null,"PROBE_TIMEOUT"));
                else {
                    try{results.add(request.get());}
                    catch(ExecutionException failed){results.add(new Check(key,"DOWN",null,"PROBE_FAILED"));}
                }
            }
        } catch(InterruptedException stopped) {
            Thread.currentThread().interrupt();
            CHECK_KEYS.forEach(key->results.add(new Check(key,"UNKNOWN",null,"PROBE_INTERRUPTED")));
        }
        return results;
    }

    private String database() throws Exception {
        try(var connection=db.getConnection();var query=connection.createStatement()){
            query.setQueryTimeout(2);
            try(var result=query.executeQuery("SELECT current_setting('server_version')")) {
                return result.next() ? "PostgreSQL "+result.getString(1) : null;
            }
        }
    }

    private String broker() throws Exception {
        var options=new ConnectionOptions().user(brokerUser).password(brokerPassword)
            .openTimeout(1500).closeTimeout(500).sslEnabled(brokerTls);
        if (!brokerVhost.isBlank()) options.virtualHost("vhost:" + brokerVhost);
        if (brokerTls) options.sslOptions().verifyHost(true);
        try(var client=Client.create();var connection=client.connect(brokerHost,brokerPort,options)){
            return connection.openFuture().get(2,TimeUnit.SECONDS)!=null ? "BROKER_HANDSHAKE_OK" : null;
        }
    }

    private String flyway() throws Exception {
        try(var connection=db.getConnection();var query=connection.createStatement()){
            query.setQueryTimeout(2);
            try(var result=query.executeQuery("""
                SELECT count(*) FILTER (WHERE success), count(*) FILTER (WHERE NOT success),
                    (array_agg(version ORDER BY installed_rank DESC) FILTER (WHERE success AND version IS NOT NULL))[1]
                FROM flyway_schema_history
                """)) {
                if(!result.next() || result.getLong(2)>0 || result.getString(3)==null)return null;
                return "V"+result.getString(3)+" · "+result.getLong(1);
            }
        }
    }

    private Queue platformQueue(CurrentUser actor) {
        return jdbc.queryForObject("""
            SELECT * FROM tmsone_platform_queue_counts(:actor,:revision)
            """, new MapSqlParameterSource("actor", actor.id()).addValue("revision", actor.authRevision()),
            (rs, n) -> new Queue("PLATFORM", new Outbox(rs.getLong(1), rs.getLong(2), rs.getLong(3)),
                new Deliveries(rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8),
                    rs.getObject(9, OffsetDateTime.class))));
    }

    private Queue queue(UUID tenant,UUID branch) {
        String scope=" WHERE tenant_id=:tenant AND branch_id=:branch";
        var args=new MapSqlParameterSource("tenant",tenant).addValue("branch",branch);
        var outbox=jdbc.queryForObject("""
            SELECT count(*) FILTER (WHERE status='PENDING'),count(*) FILTER (WHERE status='PUBLISHED'),
                count(*) FILTER (WHERE status='FAILED') FROM digital_outbox
            """+scope,args,(rs,n)->new Outbox(rs.getLong(1),rs.getLong(2),rs.getLong(3)));
        var deliveries=jdbc.queryForObject("""
            SELECT count(*) FILTER (WHERE execution_mode='PROVIDER' AND status IN ('PENDING','PROCESSING','RETRY')),
                count(*) FILTER (WHERE execution_mode='PROVIDER' AND status IN ('FAILED','DEAD_LETTER')),
                count(*) FILTER (WHERE execution_mode='PROVIDER' AND status='SUCCEEDED'),
                count(*) FILTER (WHERE execution_mode='LOCAL_PREVIEW' AND status='SUCCEEDED'),
                count(*) FILTER (WHERE execution_mode='LOCAL_PREVIEW' AND status='FAILED'),
                max(completed_at) FILTER (WHERE execution_mode='LOCAL_PREVIEW')
            FROM integration_deliveries
            """+scope,args,(rs,n)->new Deliveries(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5),
                rs.getObject(6,OffsetDateTime.class)));
        return new Queue("BRANCH",outbox,deliveries);
    }

    private static Check probe(String key,Callable<String> work) {
        long start=System.nanoTime();
        try {
            String detail=work.call();
            return new Check(key,detail==null ? "DOWN" : "UP",elapsed(start),detail==null ? "PROBE_FAILED" : detail);
        } catch(Exception unavailable) {
            return new Check(key,"DOWN",elapsed(start),"PROBE_FAILED");
        }
    }

    private static long elapsed(long start) {return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);}

    @PreDestroy
    void stop() {probes.shutdownNow();}

    record Health(String status,OffsetDateTime checkedAt,List<Check> checks,Jvm jvm,Queue queue,List<Worker> workers) { }
    record Check(String key,String status,Long durationMs,String detail) { }
    record Jvm(long heapUsedBytes,long heapMaxBytes,int processors,long uptimeMs) { }
    record Outbox(long pending,long published,long failed) { }
    record Deliveries(long pending,long failed,long succeeded,long localSucceeded,long localFailed,OffsetDateTime lastLocalPreviewAt) { }
    record Queue(String scope,Outbox outbox,Deliveries deliveries) { }
    record Worker(String key,String status) { }
}
