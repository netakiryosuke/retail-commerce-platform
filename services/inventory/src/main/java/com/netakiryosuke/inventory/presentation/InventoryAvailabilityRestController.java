package com.netakiryosuke.inventory.presentation;

import com.netakiryosuke.inventory.application.service.InventoryApplicationService;
import com.netakiryosuke.inventory.domain.valueobject.InventoryAvailability;
import com.netakiryosuke.inventory.domain.valueobject.SkuId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class InventoryAvailabilityRestController {
    private static final Pattern CANONICAL_UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final InventoryApplicationService inventoryApplicationService;

    public InventoryAvailabilityRestController(InventoryApplicationService inventoryApplicationService) {
        this.inventoryApplicationService = inventoryApplicationService;
    }

    @GetMapping(value = "/inventory-availabilities", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<InventoryAvailability>> search(@RequestParam MultiValueMap<String, String> parameters) {
        List<String> values = parameters.get("skuId");
        if (parameters.size() != 1 || values == null || values.isEmpty() || values.size() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        List<SkuId> skuIds = new ArrayList<>(values.size());
        Set<SkuId> uniqueSkuIds = new HashSet<>();
        for (String value : values) {
            if (!CANONICAL_UUID.matcher(value).matches()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            SkuId skuId = new SkuId(UUID.fromString(value));
            if (!uniqueSkuIds.add(skuId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            skuIds.add(skuId);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(inventoryApplicationService.searchAvailabilities(List.copyOf(skuIds)));
    }
}
