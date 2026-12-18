package com.tmsone.platform.integrations;

import static com.tmsone.platform.integrations.GeoModels.*;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.Flow.Subscription;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class GeoRoutingProvider {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final int MAX_BODY=2_000_000;
    private static final int MAX_SHAPE_POINTS=25_000;
    private final URI valhalla;
    private final URI photon;
    private final String token;
    private final Semaphore requests=new Semaphore(6);
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    GeoRoutingProvider(@Value("${tmsone.maps.valhalla-url:}") String valhalla,
                       @Value("${tmsone.maps.photon-url:}") String photon,
                       @Value("${tmsone.maps.valhalla-token:}") String token) {
        this.valhalla=base(valhalla);
        this.photon=base(photon);
        this.token=token;
    }

    boolean routingConfigured() { return valhalla!=null; }
    boolean geocodingConfigured() { return photon!=null; }

    Check check() {
        return new Check(probe(valhalla,"status",true),probe(photon,"status",false));
    }

    private String probe(URI configured,String path,boolean authorize) {
        if (configured==null) return "NOT_CONFIGURED";
        try {
            JsonNode status=request(configured,path,null,authorize);
            return status.isObject()&&!status.isEmpty()?"REACHABLE":"INVALID_RESPONSE";
        } catch(ResponseStatusException error) {
            return "UNREACHABLE";
        }
    }

    public Matrix matrix(List<Coordinate> points,Truck truck) {
        var locations=points.stream().map(GeoRoutingProvider::location).toList();
        var input=params(truck);
        input.put("sources",locations);
        input.put("targets",locations);
        input.put("verbose",true);
        JsonNode response=request(valhalla,"sources_to_targets",input,true);
        if (!"kilometers".equals(response.path("units").asText())) throw invalidReply();
        JsonNode values=response.path("sources_to_targets");
        int size=points.size();
        if (!values.isArray()||values.size()!=size) throw invalidReply();
        var distances=new double[size][size];
        var seconds=new int[size][size];
        for (int row=0;row<size;row++) {
            JsonNode series=values.get(row);
            if (!series.isArray()||series.size()!=size) throw invalidReply();
            for (int col=0;col<size;col++) {
                JsonNode cell=series.get(col);
                if (cell.isNull()||cell.path("time").isNull()||cell.path("distance").isNull()) {
                    distances[row][col]=-1;
                    seconds[row][col]=-1;
                } else {
                    if (cell.path("from_index").asInt(-1)!=row||cell.path("to_index").asInt(-1)!=col) throw invalidReply();
                    distances[row][col]=number(cell,"distance",20_000);
                    seconds[row][col]=(int)Math.ceil(number(cell,"time",864_000));
                }
            }
        }
        return new Matrix(distances,seconds);
    }

    public Directions directions(List<Coordinate> points,Truck truck) {
        var input=params(truck);
        input.put("locations",points.stream().map(GeoRoutingProvider::location).toList());
        input.put("directions_type","none");
        input.put("format","json");
        var trip=request(valhalla,"route",input,true).path("trip");
        var legs=trip.path("legs");
        if (trip.path("status").asInt(-1)!=0||!"kilometers".equals(trip.path("units").asText())
                ||!legs.isArray()||legs.size()!=points.size()-1) throw invalidReply();
        List<Leg> totals=new ArrayList<>();
        List<List<Double>> line=new ArrayList<>();
        for (JsonNode leg:legs) {
            var summary=leg.path("summary");
            totals.add(new Leg(number(summary,"length",20_000),(int)Math.ceil(number(summary,"time",864_000))));
            decode(leg.path("shape").asText(""),line);
        }
        if (line.size()<2) throw invalidReply();
        return new Directions(List.copyOf(totals),List.copyOf(line),OffsetDateTime.now());
    }

    List<Place> search(String address,String language) {
        var result=request(photon,"api?q="+encode(address.strip())+"&limit=5&lang="+("ar".equals(language)?"ar":"en")
            +"&bbox=51.3,22.4,57.1,26.8&countrycode=AE",null,false);
        var features=result.path("features");
        if (!features.isArray()) throw invalidReply();
        var places=new ArrayList<Place>();
        for (var feature:features) {
            if (places.size()==5) break;
            var geometry=feature.path("geometry");
            var coords=geometry.path("coordinates");
            var properties=feature.path("properties");
            if (!"Point".equals(geometry.path("type").asText())||!coords.isArray()||coords.size()<2
                    ||!coords.get(0).isNumber()||!coords.get(1).isNumber()) continue;
            double lon=coords.get(0).asDouble(),lat=coords.get(1).asDouble();
            if (!(lon>=51.3&&lon<=57.1&&lat>=22.4&&lat<=26.8)) continue;
            var labels=new LinkedHashSet<String>();
            for (String field:List.of("name","street","housenumber","district","city","state","country")) {
                String value=properties.path(field).asText("").strip();
                if (!value.isBlank()) labels.add(value.substring(0,Math.min(value.length(),90)));
            }
            if (!labels.isEmpty()) places.add(new Place(String.join(", ",labels),lat,lon));
        }
        return List.copyOf(places);
    }

    private static Map<String,Object> params(Truck spec) {
        var truck=Map.of("height",spec.heightM(),"width",spec.widthM(),"length",spec.lengthM(),"weight",spec.grossTonnes(),
            "axle_load",spec.maxAxleTonnes(),"axle_count",spec.axles(),"hazmat",spec.hazmat(),"hgv_no_access_penalty",43200);
        return new HashMap<>(Map.of("units","kilometers","costing","truck","costing_options",Map.of("truck",truck)));
    }

    private static Map<String,Object> location(Coordinate point) {
        Coordinate.from(point.latitude(),point.longitude());
        return Map.of("lat",point.latitude(),"lon",point.longitude(),"type","break");
    }

    private JsonNode request(URI endpoint,String operation,Map<String,Object> body,boolean authorize) {
        if (endpoint==null) throw new ResponseStatusException(HttpStatus.CONFLICT,"Configure this maps provider first");
        if (!requests.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"The maps provider is busy. Try again shortly");
        CompletableFuture<HttpResponse<byte[]>> running=null;
        try {
            var builder=HttpRequest.newBuilder(endpoint.resolve(operation)).timeout(Duration.ofSeconds(8))
                .header("Accept","application/json").header("User-Agent","tmsOne.ai");
            if (authorize&&!token.isBlank()) builder.header("Authorization","Bearer "+token);
            if (body!=null) {
                builder.header("Content-Type","application/json");
                builder.POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
            }
            running=http.sendAsync(builder.build(),info->new LimitedBody());
            var reply=running.get(9,TimeUnit.SECONDS);
            if (reply.statusCode()==429) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"The maps provider is temporarily rate limited");
            if (authorize&&(reply.statusCode()==400||reply.statusCode()==422)) {
                int code=JSON.readTree(reply.body()).path("error_code").asInt();
                if (Set.of(170,171,172,173,442).contains(code))
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"The routing provider found no permitted truck route");
            }
            if (reply.statusCode()!=200) throw invalidReply();
            return JSON.readTree(reply.body());
        } catch (TimeoutException timeout) {
            if(running!=null) running.cancel(true);
            throw timedOut();
        } catch (InterruptedException stopped) {
            if(running!=null) running.cancel(true);
            Thread.currentThread().interrupt();
            throw timedOut();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof HttpTimeoutException) throw timedOut();
            throw invalidReply();
        } catch (tools.jackson.core.JacksonException invalidJson) {
            throw invalidReply();
        } finally {
            requests.release();
        }
    }

    private static double number(JsonNode node,String key,double limit) {
        var value=node.path(key);
        double result=value.asDouble(Double.NaN);
        if (!value.isNumber()||!Double.isFinite(result)||result<0||result>limit) throw invalidReply();
        return result;
    }

    private static void decode(String path,List<List<Double>> line) {
        if (path.isEmpty()) throw invalidReply();
        int[] index={0};
        long latitude=0,longitude=0;
        while (index[0]<path.length()) {
            latitude+=delta(path,index);
            longitude+=delta(path,index);
            if (Math.abs(latitude)>90_000_000||Math.abs(longitude)>180_000_000||line.size()>=MAX_SHAPE_POINTS) throw invalidReply();
            var point=List.of(longitude/1e6,latitude/1e6);
            if (line.isEmpty()||!line.getLast().equals(point)) line.add(point);
        }
    }

    private static long delta(String source,int[] index) {
        long bits=0;
        for (int shift=0;shift<=30&&index[0]<source.length();shift+=5) {
            int next=source.charAt(index[0]++)-63;
            if (next<0||next>63) break;
            bits|=(long)(next&31)<<shift;
            if (next<32) return (bits&1)==0?bits>>1:~(bits>>1);
        }
        throw invalidReply();
    }

    private static URI base(String endpoint) {
        if (endpoint==null||endpoint.isBlank()) return null;
        URI result=URI.create(endpoint.strip().replaceFirst("/+$","")+"/");
        if (!Set.of("http","https").contains(result.getScheme())||result.getHost()==null||result.getUserInfo()!=null
                ||result.getQuery()!=null||result.getFragment()!=null)
            throw new IllegalArgumentException("Invalid deployment maps provider endpoint");
        return result;
    }
    private static String encode(String value) { return URLEncoder.encode(value,StandardCharsets.UTF_8); }
    private static ResponseStatusException timedOut() { return new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT,"The maps provider did not respond in time"); }
    private static ResponseStatusException invalidReply() { return new ResponseStatusException(HttpStatus.BAD_GATEWAY,"The maps provider is unavailable or returned an invalid response"); }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body=new CompletableFuture<>();
        private final ByteArrayOutputStream out=new ByteArrayOutputStream();
        private Subscription subscription;
        @Override public CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Subscription value) { subscription=value; subscription.request(1); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer:buffers) {
                if (buffer.remaining()>MAX_BODY-out.size()) {
                    subscription.cancel();
                    body.completeExceptionally(new IllegalArgumentException("Maps response exceeds its size limit"));
                    return;
                }
                var data=new byte[buffer.remaining()];
                buffer.get(data);
                out.writeBytes(data);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable failure) { body.completeExceptionally(failure); }
        @Override public void onComplete() { body.complete(out.toByteArray()); }
    }
}
