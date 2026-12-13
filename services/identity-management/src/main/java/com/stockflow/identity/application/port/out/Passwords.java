package com.stockflow.identity.application.port.out;

public interface Passwords {
    String hash(String password);
    boolean matches(String password, String hash);
}
