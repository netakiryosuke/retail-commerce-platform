package com.netakiryosuke.productmaster.presentation;

import com.netakiryosuke.productmaster.application.service.BrandApplicationService;
import com.netakiryosuke.productmaster.domain.entity.Brand;
import com.netakiryosuke.productmaster.domain.valueobject.MasterStatus;
import java.util.List;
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
    public ResponseEntity<BrandPage> search(@RequestParam(required = false) String code,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) MasterStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (!validFilter(code, 64) || !validFilter(name, 100) || page < 0 || size < 1 || size > 100) {
            throw new InvalidBrandInputException();
        }
        Page<Brand> brands = brandApplicationService.search(code, name, status, PageRequest.of(page, size));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new BrandPage(brands.getContent(),
                brands.getNumber(), brands.getSize(), brands.getTotalElements(), brands.getTotalPages()));
    }

    @GetMapping("/{brandId}")
    public ResponseEntity<Brand> lookup(@PathVariable String brandId) {
        UUID id;
        try {
            id = UUID.fromString(brandId);
        } catch (IllegalArgumentException exception) {
            throw new InvalidBrandInputException();
        }
        if (!id.toString().equals(brandId)) {
            throw new InvalidBrandInputException();
        }
        Brand brand = brandApplicationService.lookup(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .eTag("\"" + brand.version() + "\"").body(brand);
    }

    private boolean validFilter(String value, int maximumLength) {
        return value == null || (!value.isEmpty() && value.codePointCount(0, value.length()) <= maximumLength
                && value.codePoints().noneMatch(point -> Character.isISOControl(point)
                        || Character.getType(point) == Character.SURROGATE));
    }

    public record BrandPage(List<Brand> content, int page, int size, long totalElements, int totalPages) {
    }

    static final class InvalidBrandInputException extends RuntimeException {
    }
}
