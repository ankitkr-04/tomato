package com.indiaai.tomato.auth;

import com.indiaai.tomato.common.ApiException;
import com.indiaai.tomato.common.ErrorCode;
import com.indiaai.tomato.common.GeoPoint;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class AccountService {

    static final String USERNAME_RULE = "[A-Za-z0-9._-]{3,64}";
    static final int MIN_PASSWORD_BYTES = 12;
    static final int MAX_PASSWORD_BYTES = 128;

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    record Account(UUID id, String username, Role role) {}

    record Session(UUID id, Role role, TokenService.IssuedToken token) {}

    private final AccountRepository accounts;
    private final PasswordHasher passwords;
    private final TokenService tokens;
    private final TransactionTemplate transaction;

    AccountService(
            AccountRepository accounts,
            PasswordHasher passwords,
            TokenService tokens,
            TransactionTemplate transaction) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.tokens = tokens;
        this.transaction = transaction;
    }

    Session login(String username, String password) {
        Optional<AccountRepository.Credentials> found =
                accounts.findCredentials(normalize(username));
        if (found.isEmpty()) {
            passwords.checkUnknownUser(password);
            log.info("Login failed: unknown username");
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        AccountRepository.Credentials account = found.get();
        if (!passwords.matches(password, account.passwordHash())) {
            log.info("Login failed: wrong password for account {}", account.id());
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        return new Session(
                account.id(), account.role(), tokens.issue(account.id(), account.role()));
    }

    Account create(
            String username, String password, Role role, Integer capacity, GeoPoint location) {
        checkRoleFields(role, capacity, location);
        String name = normalize(username);
        // Hashing takes long, so it happens before the transaction opens a database connection.
        String hash = passwords.hash(password);
        return transaction.execute(status -> {
            UUID id =
                    accounts.insertAccount(role, name, hash)
                            .orElseThrow(() -> new ApiException(ErrorCode.USERNAME_TAKEN));
            switch (role) {
                case RIDER ->
                        accounts.insertRider(
                                id, capacity == null ? RiderCapacity.DEFAULT : capacity);
                case RESTAURANT -> accounts.insertRestaurant(id, location);
                case CUSTOMER -> accounts.insertCustomer(id, location);
                case ADMIN -> throw new IllegalStateException("Refused by checkRoleFields");
            }
            return new Account(id, name, role);
        });
    }

    /** An existing account is left alone, so a restart never resets a password. */
    void createAdminIfAbsent(String username, String password) {
        String name = normalize(username);
        if (accounts.findCredentials(name).isEmpty()) {
            accounts.insertAccount(Role.ADMIN, name, passwords.hash(password))
                    .ifPresent(id -> log.info("Created the first admin, account {}", id));
        }
    }

    private static void checkRoleFields(Role role, Integer capacity, GeoPoint location) {
        if (role == Role.ADMIN) {
            throw ApiException.invalidField("role", "must be CUSTOMER, RESTAURANT or RIDER");
        }
        if (role != Role.RIDER && capacity != null) {
            throw ApiException.invalidField("capacity", "is only for riders");
        }
        if (role == Role.RIDER && location != null) {
            throw ApiException.invalidField(
                    "location", "is not for riders, their position comes from pings");
        }
        if (role == Role.RESTAURANT && location == null) {
            throw ApiException.invalidField("location", "is required for a restaurant");
        }
    }

    private static String normalize(String username) {
        return username.toLowerCase(Locale.ROOT);
    }
}
