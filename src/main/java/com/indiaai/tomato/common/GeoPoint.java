package com.indiaai.tomato.common;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.util.random.RandomGenerator;

/** A position in degrees. */
public record GeoPoint(
        @NotNull @DecimalMin(value = "-90", message = LAT) @DecimalMax(value = "90", message = LAT)
                Double lat,
        @NotNull
                @DecimalMin(value = "-180", message = LNG)
                @DecimalMax(value = "180", message = LNG)
                Double lng) {

    private static final String LAT = "must be between -90 and 90";
    private static final String LNG = "must be between -180 and 180";
    private static final double EARTH_RADIUS_KM = 6371;
    private static final double KM_PER_DEGREE = 111.195;
    // Exactly at a pole the real factor is 0, and we divide by it.
    private static final double MIN_SHRINK = 0.01;

    /** In a straight line over the ground. */
    public double kilometresTo(GeoPoint other) {
        double halfLat = Math.toRadians(other.lat - lat) / 2;
        double halfLng = Math.toRadians(other.lng - lng) / 2;
        double haversine =
                Math.pow(Math.sin(halfLat), 2)
                        + Math.cos(Math.toRadians(lat))
                                * Math.cos(Math.toRadians(other.lat))
                                * Math.pow(Math.sin(halfLng), 2);
        // Rounding can give slightly more than 1 for two opposite points.
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(Math.min(1, haversine)));
    }

    /** A random point at most {@code radiusKm} away, spread evenly over the circle. */
    public GeoPoint randomNearby(double radiusKm, RandomGenerator random) {
        // Without the square root, points would crowd around the centre.
        double degrees = radiusKm * Math.sqrt(random.nextDouble()) / KM_PER_DEGREE;
        double direction = 2 * Math.PI * random.nextDouble();
        double newLat = Math.clamp(lat + degrees * Math.cos(direction), -90.0, 90.0);
        // Degrees of longitude shrink towards the poles.
        double shrink = Math.max(Math.cos(Math.toRadians(lat)), MIN_SHRINK);
        double newLng = Math.IEEEremainder(lng + degrees * Math.sin(direction) / shrink, 360);
        return new GeoPoint(newLat, newLng);
    }
}
