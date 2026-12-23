package com.indiaai.tomato.auth;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the first admin from the environment, because the API can never create one. */
@Component
class AdminBootstrap implements ApplicationRunner {

    private final AuthProperties properties;
    private final AccountService accounts;

    AdminBootstrap(AuthProperties properties, AccountService accounts) {
        this.properties = properties;
        this.accounts = accounts;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (properties.hasAdmin()) {
            accounts.createAdminIfAbsent(properties.adminUsername(), properties.adminPassword());
        }
    }
}
