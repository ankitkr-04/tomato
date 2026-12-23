package com.indiaai.tomato.auth;

/** How many orders a rider can carry at once. The database repeats the limits as a constraint. */
public final class RiderCapacity {

    public static final int MIN = 1;
    public static final int MAX = 10;
    public static final int DEFAULT = 2;

    private RiderCapacity() {}
}
