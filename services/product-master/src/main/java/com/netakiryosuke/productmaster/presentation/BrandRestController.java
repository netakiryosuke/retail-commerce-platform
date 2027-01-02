package com.netakiryosuke.productmaster.presentation;

import com.netakiryosuke.productmaster.application.service.BrandApplicationService;
import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/brands")
public class BrandRestController {
    private final BrandApplicationService brandApplicationService;

    public BrandRestController(BrandApplicationService brandApplicationService) {
        this.brandApplicationService = brandApplicationService;
    }

    @GetMapping
    public ResponseEntity<BrandPage> get(@RequestParam(required = false) String code,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String size) {
        int pageNumber = parsePageParameter(page, 0);
        int pageSize = parsePageParameter(size, 20);
        MasterStatus masterStatus = parseStatus(status);
        if (!validEncoding(code) || !validEncoding(name)) {
            throw new InvalidBrandFormatException();
        }
        if (!validLength(code, 64) || !validLength(name, 100)
                || pageNumber < 0 || pageSize < 1 || pageSize > 100) {
            throw new InvalidBrandInputException();
        }
        Page<Brand> brands = brandApplicationService.search(code, name, masterStatus, PageRequest.of(pageNumber, pageSize));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new BrandPage(brands.getContent(),
                brands.getNumber(), brands.getSize(), brands.getTotalElements(), brands.getTotalPages()));
    }

    @GetMapping("/{brandid}")
    public ResponseEntity<Brand> get(@PathVariable("brandid") String brandId) {
        if (!brandId.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new InvalidBrandInputException();
        }
        Brand brand = brandApplicationService.lookup(UUID.fromString(brandId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .eTag("\"" + brand.version() + "\"").body(brand);
    }

    private boolean validLength(String value, int maximumLength) {
        return value == null || (!value.isEmpty() && value.codePointCount(0, value.length()) <= maximumLength);
    }

    private boolean validEncoding(String value) {
        return value == null || value.codePoints().noneMatch(point -> point == 0
                || Character.getType(point) == Character.SURROGATE);
    }

    private int parsePageParameter(String value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value.matches("-?[0-9]+")) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException exception) {
                throw new InvalidBrandFormatException(exception);
            }
        }
        throw new InvalidBrandFormatException();
    }

    private MasterStatus parseStatus(String value) {
        if (value == null) {
            return null;
        }
        for (MasterStatus status : MasterStatus.values()) {
            if (Objects.equals(status.name(), value)) {
                return status;
            }
        }
        throw new InvalidBrandFormatException();
    }

    public record BrandPage(List<Brand> content, int page, int size, long totalElements, int totalPages) {
    }

    static final class InvalidBrandFormatException extends RuntimeException {
        InvalidBrandFormatException() {}

        InvalidBrandFormatException(Throwable cause) {
            super(cause);
        }
    }

    static final class InvalidBrandInputException extends RuntimeException {
    }
}
