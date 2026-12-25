package com.indiaai.tomato.support;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Optional;

/** The read-only tools. Code always runs the first four, a model may ask for one of the others. */
enum Tool {
    GET_ORDER("get_order", ""),
    GET_ARRIVAL("get_arrival", ""),
    GET_DELAY("get_delay", ""),
    GET_PAYMENT("get_payment", ""),
    GET_RIDER_SEARCH(
            "get_rider_search",
            "How many riders were asked to deliver this order, and how many let it pass."
                    + " Only for questions about the search for a rider."),
    LIST_RECENT_ORDERS(
            "list_recent_orders",
            "Status, time and total of the customer's last orders."
                    + " Only for questions about other orders than this one.");

    private final String apiName;
    private final String description;

    Tool(String apiName, String description) {
        this.apiName = apiName;
        this.description = description;
    }

    @JsonValue
    String apiName() {
        return apiName;
    }

    String description() {
        return description;
    }

    static Optional<Tool> named(String name) {
        return Arrays.stream(values()).filter(tool -> tool.apiName.equals(name)).findFirst();
    }
}
