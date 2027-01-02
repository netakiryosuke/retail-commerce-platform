package com.netakiryosuke.productmaster.application.service;

public class ProductResourceNotFoundException extends RuntimeException {
    ProductResourceNotFoundException() {
        super("Product resource not found");
    }

    ProductResourceNotFoundException(Throwable cause) {
        super("Product resource not found", cause);
    }
}
