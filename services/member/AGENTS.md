## Code Review Rules

### Bind customer operations to the authenticated member

For self-service lookups and writes, flag paths that trust a caller-supplied subject, member ID or public code as proof of ownership. Resolve the verified issuer and subject through the identity link. Keeping them on a separate `MemberIdentityLink` is expected. Flag coupling the `Member` aggregate itself to the provider identity. An internal lookup by the resolved member ID is safe.

### Preserve registration and promotion invariants

For registration, flag any failure path that can commit the member, registration consent or identity link without the others. Separate repositories are safe when the application transaction rolls back all writes on failure. For promotion, preserve the provisional member's ID, code and registration consent and reject stale versions. Replacing the immutable aggregate instance is safe when these values and the concurrency check survive.
