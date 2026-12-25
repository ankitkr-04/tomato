package com.indiaai.tomato.support;

import java.net.URI;

record Model(String name, URI url, String apiKey, String thinking) {

    /** The generated text would contain the key. */
    @Override
    public String toString() {
        return name;
    }
}
