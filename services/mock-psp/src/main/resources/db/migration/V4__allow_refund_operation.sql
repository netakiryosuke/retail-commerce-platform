ALTER TABLE mock_psp.psp_operations
    DROP CONSTRAINT psp_operations_operation_check,
    ADD CONSTRAINT psp_operations_operation_check
        CHECK (operation IN ('AUTHORIZE', 'VOID', 'CAPTURE', 'REFUND'));
