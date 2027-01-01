package com.netakiryosuke.inventory.configuration;

import java.util.List;
import java.util.Map;
import java.util.Objects;

final class InventoryM2mRawClaims {
    private InventoryM2mRawClaims() {
    }

    static boolean valid(Map<String, Object> claims, String issuer) {
        if (claims == null || !Objects.equals(claims.get("iss"), issuer)) {
            return false;
        }
        for (String name : List.of("iss", "azp", "sub", "typ", "scope")) {
            if (!(claims.get(name) instanceof String)) {
                return false;
            }
        }
        Object audience = claims.get("aud");
        if (!(audience instanceof String)
                && (!(audience instanceof List<?> audiences) || audiences.isEmpty()
                        || !audiences.stream().allMatch(String.class::isInstance))) {
            return false;
        }
        return validDate(claims.get("iat")) && validDate(claims.get("exp"))
                && (!claims.containsKey("nbf") || validDate(claims.get("nbf")));
    }

    private static boolean validDate(Object value) {
        if (!(value instanceof Long) && !(value instanceof Integer)) {
            return false;
        }
        long seconds = ((Number) value).longValue();
        return seconds >= Long.MIN_VALUE / 1000 && seconds <= Long.MAX_VALUE / 1000;
    }
}
