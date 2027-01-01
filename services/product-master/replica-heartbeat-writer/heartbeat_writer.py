from contextlib import AbstractContextManager
from math import floor
from pathlib import Path
from time import monotonic
from typing import Callable, Protocol

STREAM = "product_master_public_v1"
INTERVAL_SECONDS = 5
ADVANCE_SQL = (Path(__file__).resolve().parent / "advance.sql").read_text(encoding="utf-8")


class HeartbeatRejected(RuntimeError):
    pass


class Transaction(Protocol):
    def execute(self, statement: str, parameters: tuple[str]) -> int:
        """Return the number of rows returned by the bound UPDATE before commit."""
        ...

    def commit(self) -> None:
        ...


class StopSignal(Protocol):
    def is_set(self) -> bool:
        ...

    def wait(self, timeout: float) -> bool:
        ...


def advance(transaction_factory: Callable[[], AbstractContextManager[Transaction]]) -> None:
    committed = False
    with transaction_factory() as transaction:
        affected = transaction.execute(ADVANCE_SQL, (STREAM,))
        if type(affected) is not int or affected != 1:
            raise HeartbeatRejected("Heartbeat update did not return exactly one row")
        transaction.commit()
        committed = True
    if not committed:
        raise HeartbeatRejected("Heartbeat transaction did not complete")


def run(transaction_factory: Callable[[], AbstractContextManager[Transaction]],
        stop: StopSignal, clock: Callable[[], float] = monotonic) -> None:
    deadline = clock()
    while not stop.is_set():
        started = clock()
        advance(transaction_factory)
        deadline = max(deadline + INTERVAL_SECONDS, started + INTERVAL_SECONDS)
        finished = clock()
        if finished > deadline:
            deadline += (floor((finished - deadline) / INTERVAL_SECONDS) + 1) * INTERVAL_SECONDS
        if stop.wait(max(0.0, deadline - clock())):
            return
