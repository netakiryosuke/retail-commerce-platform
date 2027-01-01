package com.netakiryosuke.mockpsp.application.service;

class AuthorizationVoidNotFoundException extends RuntimeException {
    AuthorizationVoidNotFoundException() {
        super("Authorization void not found");
    }
}
