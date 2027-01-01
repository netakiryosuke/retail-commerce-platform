package com.netakiryosuke.mockpsp.application.service;

class AuthorizationNotFoundException extends RuntimeException {
    AuthorizationNotFoundException() {
        super("Authorization not found");
    }
}
