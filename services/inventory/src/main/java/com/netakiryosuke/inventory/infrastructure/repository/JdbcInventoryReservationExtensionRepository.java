package com.netakiryosuke.inventory.infrastructure.repository;

import com.netakiryosuke.inventory.domain.entity.InventoryReservationExtension;
import com.netakiryosuke.inventory.domain.repository.InventoryReservationExtensionRepository;
import com.netakiryosuke.inventory.domain.valueobject.AttemptId;
import com.netakiryosuke.inventory.domain.valueobject.ExtensionId;
import com.netakiryosuke.inventory.domain.valueobject.ReservationId;
import com.netakiryosuke.inventory.infrastructure.dao.InventoryReservationExtensionDao;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcInventoryReservationExtensionRepository implements InventoryReservationExtensionRepository {
    private final InventoryReservationExtensionDao inventoryReservationExtensionDao;

    public JdbcInventoryReservationExtensionRepository(InventoryReservationExtensionDao inventoryReservationExtensionDao) {
        this.inventoryReservationExtensionDao = inventoryReservationExtensionDao;
    }

    @Override
    public Optional<InventoryReservationExtension> findById(ExtensionId extensionId) {
        return inventoryReservationExtensionDao.selectById(extensionId.value()).map(this::restore);
    }

    @Override
    public Optional<InventoryReservationExtension> findByReservationIdAndAttemptId(ReservationId reservationId, AttemptId attemptId) {
        return inventoryReservationExtensionDao.selectByAttempt(reservationId.value(), attemptId.value()).map(this::restore);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public InventoryReservationExtension save(InventoryReservationExtension extension) {
        int affected = inventoryReservationExtensionDao.insert(new InventoryReservationExtensionDao.ExtensionRow(
                extension.id().value(), extension.reservationId().value(), extension.attemptId().value(),
                extension.effectiveExpiresAt().atOffset(ZoneOffset.UTC), extension.evaluatedAt().atOffset(ZoneOffset.UTC),
                extension.extended()));
        if (affected != 1) {
            throw new IllegalStateException("Unexpected inventory reservation extension insert count");
        }
        return extension;
    }

    private InventoryReservationExtension restore(InventoryReservationExtensionDao.ExtensionRow row) {
        return new InventoryReservationExtension(new ExtensionId(row.id()), new ReservationId(row.reservationId()),
                new AttemptId(row.attemptId()), row.effectiveExpiresAt().toInstant(), row.evaluatedAt().toInstant(),
                row.extended());
    }
}
