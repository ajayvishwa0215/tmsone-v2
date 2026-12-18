package com.tmsone.platform.integrations;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public final class GeoModels {
    private GeoModels() { }
    public record Coordinate(@NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
                             @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude) {
        public static Coordinate from(double lat,double lon) {
            if (!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)
                throw new IllegalArgumentException("Invalid WGS84 coordinate");
            return new Coordinate(lat,lon);
        }
    }
    public record Truck(@NotNull @DecimalMin("0.5") @DecimalMax("10") Double heightM,
                        @NotNull @DecimalMin("0.5") @DecimalMax("8") Double widthM,
                        @NotNull @DecimalMin("1") @DecimalMax("40") Double lengthM,
                        @NotNull @DecimalMin("1") @DecimalMax("100") Double grossTonnes,
                        @NotNull @DecimalMin("0.5") @DecimalMax("40") Double maxAxleTonnes,
                        @NotNull @Min(2) @Max(20) Integer axles,boolean hazmat) { }
    public record Request(@NotNull @Size(min=2,max=12) List<@NotNull @Valid Coordinate> points,@NotNull @Valid Truck truck) { }
    public record Matrix(double[][] kilometres,int[][] seconds) { }
    public record Leg(double kilometres,int seconds) { }
    public record Directions(List<Leg> legs,List<List<Double>> geometry,OffsetDateTime calculatedAt) { }
    public record Place(String label,double latitude,double longitude) { }
    public record Settings(@NotNull Boolean routingEnabled,@NotNull Boolean geocodingEnabled) { }
    public record Status(boolean routingConfigured,boolean geocodingConfigured,boolean routingEnabled,boolean geocodingEnabled) { }
    record Search(@NotBlank @Size(min=3,max=180) String address,@Pattern(regexp="en|ar") String language) { }
    record Check(String routing,String geocoding) { }
}
