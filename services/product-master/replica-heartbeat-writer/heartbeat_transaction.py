from contextlib import AbstractContextManager, contextmanager
from typing import Callable, Iterator, Protocol, Sequence

from heartbeat_writer import ADVANCE_SQL, STREAM, Transaction


class HeartbeatConnectionError(RuntimeError):
    pass


class RawCursor(Protocol):
    def execute(self, statement: str, parameters: tuple[str]) -> object:
        ...

    def fetchmany(self, size: int) -> Sequence[object]:
        ...


class VerifiedRawConnection(Protocol):
    autocommit: bool

    def cursor(self) -> AbstractContextManager[RawCursor]:
        ...

    def commit(self) -> None:
        ...

    def rollback(self) -> None:
        ...

    def close(self) -> None:
        ...


class _HeartbeatTransaction:
    def __init__(self, connection: VerifiedRawConnection):
        self._connection = connection
        self._executed = False
        self._affected = 0
        self.committed = False

    def execute(self, statement: str, parameters: tuple[str]) -> int:
        if self._executed or self.committed or statement != ADVANCE_SQL or parameters != (STREAM,):
            raise HeartbeatConnectionError("Heartbeat statement rejected")
        self._executed = True
        try:
            with self._connection.cursor() as cursor:
                cursor.execute(ADVANCE_SQL, (STREAM,))
                affected = len(cursor.fetchmany(2))
            self._affected = affected
        except Exception:
            raise HeartbeatConnectionError("Heartbeat statement failed") from None
        return self._affected

    def commit(self) -> None:
        if not self._executed or self._affected != 1 or self.committed:
            raise HeartbeatConnectionError("Heartbeat commit rejected")
        try:
            self._connection.commit()
        except Exception:
            raise HeartbeatConnectionError("Heartbeat commit outcome unknown") from None
        self.committed = True


@contextmanager
def transaction(open_verified_raw_connection: Callable[[], VerifiedRawConnection]) -> Iterator[Transaction]:
    try:
        connection = open_verified_raw_connection()
    except Exception:
        raise HeartbeatConnectionError("Heartbeat connection failed") from None
    heartbeat_transaction = _HeartbeatTransaction(connection)
    try:
        try:
            autocommit = connection.autocommit
        except Exception:
            raise HeartbeatConnectionError("Heartbeat connection validation failed") from None
        if autocommit is not False:
            raise HeartbeatConnectionError("Heartbeat autocommit rejected")
        yield heartbeat_transaction
    finally:
        try:
            if not heartbeat_transaction.committed:
                connection.rollback()
        except Exception:
            raise HeartbeatConnectionError("Heartbeat rollback failed") from None
        finally:
            try:
                connection.close()
            except Exception:
                raise HeartbeatConnectionError("Heartbeat close failed") from None
