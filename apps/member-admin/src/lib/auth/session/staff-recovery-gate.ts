import "server-only";

type RecoveryGateRow = Readonly<{ accepting: boolean; epoch: string; same_server: boolean }>;

export class StaffRecoveryGate {
  #observedEpoch: bigint | undefined;
  #recoveryRequired = false;

  failed(): Error {
    this.#recoveryRequired = true;
    return new Error("Staff session database unavailable");
  }

  observe(row: RecoveryGateRow | undefined): void {
    if (!row || typeof row.accepting !== "boolean" || typeof row.same_server !== "boolean" ||
        typeof row.epoch !== "string" || !/^[1-9][0-9]*$/.test(row.epoch)) {
      throw this.failed();
    }
    const epoch = BigInt(row.epoch);
    if (this.#observedEpoch !== undefined && epoch < this.#observedEpoch) throw this.failed();
    if (this.#recoveryRequired) {
      if (this.#observedEpoch === undefined || epoch <= this.#observedEpoch) {
        throw new Error("Staff session recovery required");
      }
      if (!row.accepting || !row.same_server) throw new Error("Staff session acceptance closed");
      this.#recoveryRequired = false;
    }
    this.#observedEpoch = epoch;
    if (!row.accepting || !row.same_server) throw new Error("Staff session acceptance closed");
  }

  assertCommitted(): void {
    if (this.#recoveryRequired) throw new Error("Staff session recovery required");
  }
}
